/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(
  androidx.compose.material3.ExperimentalMaterial3Api::class,
  androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package moe.rukamori.archivetune.ui.menu

import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.equalizer.VibraEqualizerPresets
import app.vibra.ui.components.*
import app.vibra.ui.components.VibraAlertDialog as AlertDialog
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraFieldShape
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraTextFieldColors
import app.vibra.ui.motion.VibraIconButton as IconButton
import app.vibra.ui.theme.VibraTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.viewmodels.EqualizerEffect
import moe.rukamori.archivetune.viewmodels.EqualizerProfileUiModel
import moe.rukamori.archivetune.viewmodels.EqualizerScreenState
import moe.rukamori.archivetune.viewmodels.EqualizerUiModel
import moe.rukamori.archivetune.viewmodels.EqualizerViewModel

// Vibra: returns a launcher lambda only when the device exposes a resolvable system EQ activity.
@Composable
fun rememberSystemEqualizerAction(
  audioSessionId: Int,
  launchIntent: ((Intent) -> Unit)? = null,
): (() -> Unit)? {
  val context = LocalContext.current
  return remember(context, audioSessionId, launchIntent) {
    val intent =
      Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
        putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
        putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
        putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
      }
    if (intent.resolveActivity(context.packageManager) != null) {
      {
        if (launchIntent != null) {
          launchIntent(intent)
        } else {
          runCatching { context.startActivity(intent) }
        }
      }
    } else {
      null
    }
  }
}

@Composable
fun EqualizerDialog(
  onDismiss: () -> Unit,
  openSystemEqualizer: (() -> Unit)? = null,
  viewModel: EqualizerViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val resources = LocalResources.current
  val snackbarHostState = remember { SnackbarHostState() }
  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      uri?.let(viewModel::importProfiles)
    }
  val exportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
      uri ->
      uri?.let(viewModel::exportProfile)
    }

  LaunchedEffect(viewModel, resources, importLauncher, exportLauncher) {
    viewModel.effects.collect { effect ->
      when (effect) {
        is EqualizerEffect.ShowMessage -> {
          val message =
            effect.quantity?.let { resources.getString(effect.messageResId, it) }
              ?: resources.getString(effect.messageResId)
          snackbarHostState.showSnackbar(message)
        }

        EqualizerEffect.OpenImportDocument -> {
          importLauncher.launch(arrayOf("application/json", "text/json", "text/plain"))
        }

        is EqualizerEffect.CreateExportDocument -> {
          exportLauncher.launch(effect.suggestedName)
        }
      }
    }
  }

  VibraBottomSheet(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().padding(horizontal = VibraDialogTokens.ShellHorizontalPadding)) {
      EqualizerScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onDismiss = onDismiss,
        onOpenSystemEqualizer = openSystemEqualizer,
        onEnabledChange = viewModel::setEnabled,
        onPresetClick = viewModel::applyPreset,
        onBandValueChange = viewModel::updateBandDraft,
        onBandValueChangeFinished = viewModel::commitBands,
        onResetAll = viewModel::resetAll,
        onOutputGainEnabledChange = viewModel::setOutputGainEnabled,
        onOutputGainValueChange = viewModel::updateOutputGainDraft,
        onOutputGainValueChangeFinished = viewModel::commitOutputGain,
        onBassBoostValueChange = viewModel::updateBassBoostDraft,
        onBassBoostValueChangeFinished = viewModel::commitBassBoost,
        onVirtualizerValueChange = viewModel::updateVirtualizerDraft,
        onVirtualizerValueChangeFinished = viewModel::commitVirtualizer,
        onAutoHeadroomEnabledChange = viewModel::setAutoHeadroomEnabled,
        onShowSaveProfile = viewModel::showSaveProfileDialog,
        onProfileNameChange = viewModel::updateProfileName,
        onSaveProfile = viewModel::saveProfile,
        onDismissSaveProfile = viewModel::dismissSaveProfileDialog,
        onShowManageProfiles = viewModel::showManageProfiles,
        onDismissManageProfiles = viewModel::dismissManageProfiles,
        onApplyProfile = viewModel::applyProfile,
        onDeleteProfile = viewModel::deleteProfile,
        onImportProfiles = viewModel::requestImport,
        onExportProfile = viewModel::requestExport,
      )
    }
  }
}

@Composable
private fun EqualizerScreen(
  state: EqualizerScreenState,
  snackbarHostState: SnackbarHostState,
  onDismiss: () -> Unit,
  onOpenSystemEqualizer: (() -> Unit)?,
  onEnabledChange: (Boolean) -> Unit,
  onPresetClick: (String) -> Unit,
  onBandValueChange: (Int, Int) -> Unit,
  onBandValueChangeFinished: () -> Unit,
  onResetAll: () -> Unit,
  onOutputGainEnabledChange: (Boolean) -> Unit,
  onOutputGainValueChange: (Int) -> Unit,
  onOutputGainValueChangeFinished: () -> Unit,
  onBassBoostValueChange: (Int) -> Unit,
  onBassBoostValueChangeFinished: () -> Unit,
  onVirtualizerValueChange: (Int) -> Unit,
  onVirtualizerValueChangeFinished: () -> Unit,
  onAutoHeadroomEnabledChange: (Boolean) -> Unit,
  onShowSaveProfile: () -> Unit,
  onProfileNameChange: (String) -> Unit,
  onSaveProfile: () -> Unit,
  onDismissSaveProfile: () -> Unit,
  onShowManageProfiles: () -> Unit,
  onDismissManageProfiles: () -> Unit,
  onApplyProfile: (String) -> Unit,
  onDeleteProfile: (String) -> Unit,
  onImportProfiles: () -> Unit,
  onExportProfile: (String) -> Unit,
) {
  Box(Modifier.fillMaxWidth()) {
    when (state) {
      is EqualizerScreenState.Success ->
        EqualizerContent(
          model = state.model,
          onApplyProfile = onApplyProfile,
          onDismiss = onDismiss,
          onOpenSystemEqualizer = onOpenSystemEqualizer,
          onEnabledChange = onEnabledChange,
          onPresetClick = onPresetClick,
          onBandValueChange = onBandValueChange,
          onBandValueChangeFinished = onBandValueChangeFinished,
          onResetAll = onResetAll,
          onOutputGainEnabledChange = onOutputGainEnabledChange,
          onOutputGainValueChange = onOutputGainValueChange,
          onOutputGainValueChangeFinished = onOutputGainValueChangeFinished,
          onBassBoostValueChange = onBassBoostValueChange,
          onBassBoostValueChangeFinished = onBassBoostValueChangeFinished,
          onVirtualizerValueChange = onVirtualizerValueChange,
          onVirtualizerValueChangeFinished = onVirtualizerValueChangeFinished,
          onAutoHeadroomEnabledChange = onAutoHeadroomEnabledChange,
          onShowSaveProfile = onShowSaveProfile,
          onShowManageProfiles = onShowManageProfiles,
          onImportProfiles = onImportProfiles,
        )
      EqualizerScreenState.Loading ->
        MenuCard {
          Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
            VibraLoadingIndicator()
          }
        }
      is EqualizerScreenState.Error ->
        MenuCard {
          Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.equalizer), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(state.messageResId))
            if (onOpenSystemEqualizer != null) {
              VibraDialogButton(onClick = onOpenSystemEqualizer, primary = true) {
                Text(stringResource(R.string.eq_open_system_equalizer))
              }
            }
            VibraDialogButton(onClick = onDismiss) {
              Text(stringResource(R.string.vibra_menu_done))
            }
          }
        }
    }
    SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter))
  }

  val model = (state as? EqualizerScreenState.Success)?.model
  if (model?.saveProfileDialog?.visible == true) {
    SaveProfileDialog(
      name = model.saveProfileDialog.name,
      onNameChange = onProfileNameChange,
      onSave = onSaveProfile,
      onDismiss = onDismissSaveProfile,
    )
  }
  if (model?.manageProfilesVisible == true) {
    ManageProfilesDialog(
      profiles = model.profiles,
      onApply = onApplyProfile,
      onDelete = onDeleteProfile,
      onExport = onExportProfile,
      onDismiss = onDismissManageProfiles,
    )
  }
}

@Composable
private fun EqualizerContent(
  model: EqualizerUiModel,
  onApplyProfile: (String) -> Unit,
  onDismiss: () -> Unit,
  onOpenSystemEqualizer: (() -> Unit)?,
  onEnabledChange: (Boolean) -> Unit,
  onPresetClick: (String) -> Unit,
  onBandValueChange: (Int, Int) -> Unit,
  onBandValueChangeFinished: () -> Unit,
  onResetAll: () -> Unit,
  onOutputGainEnabledChange: (Boolean) -> Unit,
  onOutputGainValueChange: (Int) -> Unit,
  onOutputGainValueChangeFinished: () -> Unit,
  onBassBoostValueChange: (Int) -> Unit,
  onBassBoostValueChangeFinished: () -> Unit,
  onVirtualizerValueChange: (Int) -> Unit,
  onVirtualizerValueChangeFinished: () -> Unit,
  onAutoHeadroomEnabledChange: (Boolean) -> Unit,
  onShowSaveProfile: () -> Unit,
  onShowManageProfiles: () -> Unit,
  onImportProfiles: () -> Unit,
) {
  Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    val selectedProfileName =
      (0 until model.profiles.size).map { model.profiles[it] }.firstOrNull { it.isSelected }?.name
    val selectedPresetResId =
      (0 until model.presets.size).map { model.presets[it] }.firstOrNull { it.isSelected }?.nameResId
    val selectedName =
      selectedProfileName
        ?: selectedPresetResId?.let { stringResource(it) }
        ?: stringResource(R.string.eq_custom_profile)
    val equalizerLabel = stringResource(R.string.equalizer)
    ControlSheetHeader(
      stringResource(R.string.equalizer),
      stringResource(R.string.vibra_menu_profile, menuDisplayText(selectedName)),
      R.drawable.ic_solar_soundwave,
      trailing = {
        VibraSwitch(
          checked = model.enabled,
          onCheckedChange = onEnabledChange,
          modifier = Modifier.semantics { contentDescription = equalizerLabel },
        )
      },
    )
    if (model.isCastActive) {
      MenuCard {
        Text(
          text = stringResource(R.string.vibra_eq_cast_unavailable),
          style = MaterialTheme.typography.bodySmall,
          color = app.vibra.ui.theme.VibraNoir.Secondary,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        )
      }
    }
    MenuCard {
      Row(
        Modifier.fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        EqualizerPresetPill(
          label = stringResource(R.string.eq_flat),
          selected = model.selectedProfileId == VibraEqualizerPresets.FLAT_ID,
          onClick = { onPresetClick(VibraEqualizerPresets.FLAT_ID) },
        )
        repeat(model.profiles.size) { index ->
          val profile = model.profiles[index]
          EqualizerPresetPill(
            label = menuDisplayText(profile.name),
            selected = profile.isSelected,
            onClick = { onApplyProfile(profile.id) },
          )
        }
        VibraDialogPillButton(
          onClick = onShowSaveProfile,
          enabled = model.enabled,
          primary = false,
          height = 40.dp,
        ) {
          Icon(painterResource(R.drawable.ic_solar_add), null, Modifier.size(16.dp))
          Text(stringResource(R.string.save))
        }
        repeat(model.presets.size) { index ->
          val preset = model.presets[index]
          if (preset.id != VibraEqualizerPresets.FLAT_ID) {
            EqualizerPresetPill(
              label = menuDisplayText(stringResource(preset.nameResId)),
              selected = preset.isSelected,
              onClick = { onPresetClick(preset.id) },
            )
          }
        }
      }
    }
    MenuCard {
      BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
        val cell = maxOf(48.dp, maxWidth / model.bands.size.coerceAtLeast(1))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
          repeat(model.bands.size) { index ->
            val band = model.bands[index]
            EqualizerBandControl(
              band.levelMb,
              model.minimumBandLevelMb,
              model.maximumBandLevelMb,
              shortFrequency(band.centerFrequencyHz),
              shortDecibels(band.levelMb),
              model.enabled,
              onValueChange = { onBandValueChange(index, it) },
              onFinished = onBandValueChangeFinished,
              modifier = Modifier.width(cell),
            )
          }
        }
      }
    }
    MenuCard {
      Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EqualizerStrengthRow(
          title = stringResource(R.string.vibra_menu_bass),
          value = model.bassBoostStrength,
          effectEnabled = model.bassBoostEnabled,
          enabled = model.enabled,
          onValueChange = onBassBoostValueChange,
          onFinished = onBassBoostValueChangeFinished,
        )
        EqualizerStrengthRow(
          title = stringResource(R.string.eq_virtualizer),
          value = model.virtualizerStrength,
          effectEnabled = model.virtualizerEnabled,
          enabled = model.enabled,
          onValueChange = onVirtualizerValueChange,
          onFinished = onVirtualizerValueChangeFinished,
        )
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      VibraDialogButton(onClick = onResetAll, modifier = Modifier.weight(1f)) {
        Text(stringResource(R.string.reset))
      }
      VibraDialogButton(onClick = onDismiss, primary = true, modifier = Modifier.weight(1f)) {
        Text(stringResource(R.string.vibra_menu_done))
      }
    }
    MenuCard {
      Column(
        Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        ToggleSlider(
          title = stringResource(R.string.eq_output_gain),
          description = stringResource(R.string.vibra_menu_output_gain_description),
          enabled = model.outputGainEnabled,
          controlsEnabled = model.enabled && !model.autoHeadroomEnabled,
          value = model.outputGainMb,
          valueRange = -1500..1500,
          valueLabel = formatDecibels(model.outputGainMb),
          onEnabledChange = onOutputGainEnabledChange,
          onValueChange = onOutputGainValueChange,
          onValueChangeFinished = onOutputGainValueChangeFinished,
        )
      }
      VibraDialogDivider()
      SettingsToggle(
        stringResource(R.string.vibra_menu_headroom_title),
        stringResource(R.string.vibra_menu_headroom_description),
        model.autoHeadroomEnabled,
        model.enabled,
        onAutoHeadroomEnabledChange,
      )
      VibraDialogDivider()
      MediaMenuRow(
        headlineContent = { Text(stringResource(R.string.eq_profiles)) },
        modifier = Modifier.clickable { onShowManageProfiles() },
      )
      MediaMenuRow(
        headlineContent = { Text(stringResource(R.string.eq_import)) },
        modifier = Modifier.clickable { onImportProfiles() },
      )
      if (onOpenSystemEqualizer != null) {
        MediaMenuRow(
          headlineContent = { Text(stringResource(R.string.vibra_menu_system_equalizer)) },
          modifier = Modifier.clickable { onOpenSystemEqualizer() },
        )
      }
    }
  }
}

// Vibra: Layer-3 additive preset pill inside MenuCard (DESIGN.md §7), avoiding dark opaque cutouts.
@Composable
private fun EqualizerPresetPill(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  VibraDialogPillButton(
    onClick = onClick,
    primary = selected,
    height = 40.dp,
    modifier = Modifier.semantics { this.selected = selected },
  ) {
    Text(label, maxLines = 1)
  }
}

@Composable
private fun EqualizerStrengthRow(
  title: String,
  value: Int,
  effectEnabled: Boolean,
  enabled: Boolean,
  onValueChange: (Int) -> Unit,
  onFinished: () -> Unit,
) {
  val colors = VibraTheme.colors
  val effectiveValue = if (effectEnabled) value else 0
  val percentLabel = "${effectiveValue / 10}%"
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = if (enabled) colors.accent else colors.accent.copy(alpha = 0.45f),
        modifier = Modifier.weight(1f),
      )
      Text(
        text = percentLabel,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = if (enabled) colors.muted else colors.muted.copy(alpha = colors.muted.alpha * 0.55f),
      )
    }
    ReferenceSlider(
      value = effectiveValue.toFloat(),
      label = title,
      valueLabel = percentLabel,
      valueRange = 0f..1000f,
      enabled = enabled,
      onValueChange = { onValueChange(it.roundToInt()) },
      onValueChangeFinished = onFinished,
    )
  }
}

@Composable
private fun ToggleSlider(
  title: String,
  description: String,
  enabled: Boolean,
  controlsEnabled: Boolean,
  value: Int,
  valueRange: IntRange,
  valueLabel: String,
  onEnabledChange: (Boolean) -> Unit,
  onValueChange: (Int) -> Unit,
  onValueChangeFinished: () -> Unit,
) {
  val colors = VibraTheme.colors
  val sliderEnabled = controlsEnabled && enabled
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          color = if (controlsEnabled) colors.accent else colors.accent.copy(alpha = 0.45f),
        )
        Text(
          text = description,
          style = MaterialTheme.typography.bodySmall,
          color =
            if (controlsEnabled) colors.secondary
            else colors.secondary.copy(alpha = colors.secondary.alpha * 0.6f),
        )
      }
      VibraSwitch(
        checked = enabled,
        onCheckedChange = onEnabledChange,
        enabled = controlsEnabled,
      )
    }
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      ReferenceSlider(
        value = value.toFloat(),
        label = title,
        valueLabel = valueLabel,
        onValueChange = { onValueChange(it.roundToInt()) },
        onValueChangeFinished = onValueChangeFinished,
        enabled = sliderEnabled,
        valueRange = valueRange.first.toFloat()..valueRange.last.toFloat(),
        modifier = Modifier.weight(1f),
      )
      ValuePill(valueLabel, enabled = sliderEnabled)
    }
  }
}

@Composable
private fun SettingsToggle(
  title: String,
  description: String,
  checked: Boolean,
  enabled: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  VibraDialogOptionRow(
    title = title,
    subtitle = description,
    enabled = enabled,
    onClick = { onCheckedChange(!checked) },
    trailing = {
      VibraSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    },
  )
}

@Composable
private fun ValuePill(
  value: String,
  enabled: Boolean = true,
) {
  VibraDialogPillBadge(
    label = value,
    modifier = Modifier.alpha(if (enabled) 1f else 0.45f),
  )
}

@Composable
private fun SaveProfileDialog(
  name: String,
  onNameChange: (String) -> Unit,
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = stringResource(R.string.eq_save_profile)) },
    text = {
      TextField(
        shape = VibraFieldShape,
        colors = vibraTextFieldColors(),
        value = name,
        onValueChange = onNameChange,
        label = { Text(text = stringResource(R.string.eq_profile_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      VibraDialogButton(primary = true, onClick = onSave, enabled = name.isNotBlank()) {
        Text(text = stringResource(R.string.save))
      }
    },
    dismissButton = {
      VibraDialogButton(onClick = onDismiss) { Text(text = stringResource(R.string.eq_close)) }
    },
  )
}

@Composable
private fun ManageProfilesDialog(
  profiles: moe.rukamori.archivetune.viewmodels.EqualizerProfileUiModels,
  onApply: (String) -> Unit,
  onDelete: (String) -> Unit,
  onExport: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = stringResource(R.string.eq_profiles)) },
    text = {
      LazyColumn(
        modifier = Modifier.fillMaxWidth().height(360.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items(count = profiles.size, key = { profiles[it].id }, contentType = { "profile" }) { index
          ->
          ProfileRow(profiles[index], onApply, onDelete, onExport)
        }
      }
    },
    confirmButton = {
      VibraDialogButton(primary = true, onClick = onDismiss) {
        Text(text = stringResource(R.string.eq_close))
      }
    },
  )
}

@Composable
private fun ProfileRow(
  profile: EqualizerProfileUiModel,
  onApply: (String) -> Unit,
  onDelete: (String) -> Unit,
  onExport: (String) -> Unit,
) {
  VibraDialogOptionRow(
    title = profile.name.ifBlank { stringResource(R.string.eq_imported_profile) },
    subtitle = stringResource(R.string.eq_custom_profile),
    iconRes = if (profile.isSelected) R.drawable.ic_solar_check else R.drawable.ic_solar_soundwave,
    onClick = { onApply(profile.id) },
    trailing = {
      Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        IconButton(onClick = { onExport(profile.id) }) {
          Icon(
            painter = painterResource(R.drawable.ic_solar_share),
            contentDescription = stringResource(R.string.export),
            tint = app.vibra.ui.theme.VibraNoir.Muted,
            modifier = Modifier.size(18.dp),
          )
        }
        IconButton(onClick = { onDelete(profile.id) }) {
          Icon(
            painter = painterResource(R.drawable.ic_solar_trash),
            contentDescription = stringResource(R.string.delete),
            tint = app.vibra.ui.theme.VibraNoir.Danger,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    },
  )
}

@Composable
private fun formatDecibels(valueMb: Int): String =
  stringResource(R.string.eq_decibels, valueMb / 100f)

// Vibra: pure arithmetic formatting without per-composition DecimalFormat allocations.
private fun shortDecibels(valueMb: Int): String {
  val tenths = (valueMb / 10.0).roundToInt()
  if (tenths == 0) return "0"
  val sign = if (tenths > 0) "+" else "-"
  val absTenths = abs(tenths)
  val whole = absTenths / 10
  val frac = absTenths % 10
  return if (frac == 0) "$sign$whole" else "$sign$whole.$frac"
}

private fun shortFrequency(hz: Int): String {
  if (hz < 1000) return hz.toString()
  val kTenths = (hz / 100.0).roundToInt()
  val whole = kTenths / 10
  val frac = kTenths % 10
  return if (frac == 0) "${whole}k" else "$whole.${frac}k"
}
