/*
 * Vibra (2026) — persistent playlist cover presentation.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.components

// Vibra: independent radii follow the global rounding style.
import app.vibra.ui.theme.adaptiveRoundedCornerShape

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.stringPreferencesKey
import app.vibra.domain.settings.SettingsRepository
import app.vibra.domain.settings.currentSettingsRepository
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import coil3.compose.AsyncImage
import moe.rukamori.archivetune.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/** Shape metadata stays in app settings; media files and remote playlists are unchanged. */
enum class PlaylistCoverStyle(@StringRes val label: Int) {
  Rounded(R.string.vibra_shape_round),
  Pentagon(R.string.vibra_shape_pentagon),
  Circle(R.string.vibra_shape_circle),
  // Saved by name: new shapes go after the originals, an unknown name falls back to Rounded.
  Flower(R.string.vibra_shape_flower),
  Cookie(R.string.vibra_shape_cookie),
  Sunny(R.string.vibra_shape_sunny),
  Clover(R.string.vibra_shape_clover),
  Puffy(R.string.vibra_shape_puffy),
  Gem(R.string.vibra_shape_gem),
  Heart(R.string.vibra_shape_heart),
  Star(R.string.vibra_shape_star),
  Burst(R.string.vibra_shape_burst),
}

fun playlistCoverStyleKey(id: String) = stringPreferencesKey("playlistCoverStyle:$id")

fun parsePlaylistCoverStyle(value: String) =
  PlaylistCoverStyle.entries.firstOrNull { it.name == value } ?: PlaylistCoverStyle.Rounded

@Composable
fun PlaylistCoverStyle.shape(): Shape =
  when (this) {
    PlaylistCoverStyle.Pentagon -> VibraShapes.Pentagon
    PlaylistCoverStyle.Rounded -> VibraShapes.AlbumCover
    PlaylistCoverStyle.Circle -> CircleShape
    PlaylistCoverStyle.Flower -> VibraShapes.Flower
    PlaylistCoverStyle.Cookie -> VibraShapes.Cookie9
    PlaylistCoverStyle.Sunny -> VibraShapes.Sunny
    PlaylistCoverStyle.Clover -> MaterialShapes.Clover4Leaf.toShape()
    PlaylistCoverStyle.Puffy -> MaterialShapes.Puffy.toShape()
    PlaylistCoverStyle.Gem -> MaterialShapes.Gem.toShape()
    PlaylistCoverStyle.Heart -> MaterialShapes.Heart.toShape()
    PlaylistCoverStyle.Star -> VibraEmotionalShapes.Star.toShape()
    PlaylistCoverStyle.Burst -> MaterialShapes.SoftBoom.toShape()
  }

private const val PlaylistCoverStylePrefix = "playlistCoverStyle:"

/**
 * One collector for every cover in the app. Library grids, home cards and picker rows read this
 * map instead of each starting its own DataStore collection (and re-mapping every preference
 * write on the main thread, once per visible row).
 */
private object PlaylistCoverStyles {
  val byPlaylist = mutableStateMapOf<String, String>()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  @Volatile private var startedRepository: SettingsRepository? = null
  private var collectionJob: Job? = null

  fun start(settings: SettingsRepository) {
    if (startedRepository === settings) return
    synchronized(this) {
      if (startedRepository === settings) return
      startedRepository = settings
      collectionJob?.cancel()
      collectionJob =
        scope.launch {
          settings
            .observeStringsByPrefix(PlaylistCoverStylePrefix)
            .flowOn(Dispatchers.Default)
            .collect { latest ->
              byPlaylist.keys.retainAll(latest.keys)
              byPlaylist.putAll(latest)
            }
        }
    }
  }
}

@Composable
fun rememberPlaylistCoverShape(id: String): Shape {
  val settings = currentSettingsRepository()
  SideEffect { PlaylistCoverStyles.start(settings) }
  // Until the shared map's first emission, the in-memory preference cache avoids a default flash.
  val style =
    PlaylistCoverStyles.byPlaylist[id]
      ?: settings.currentOrDefault(playlistCoverStyleKey(id), PlaylistCoverStyle.Rounded.name)
  return parsePlaylistCoverStyle(style).shape()
}

/**
 * Hero cover + inline horizontal shape strip for Create/Edit Playlist dialogs.
 * Hierarchy: big tappable cover at top (morphed live to [selectedStyle]) -> lightweight horizontal
 * shape selector directly underneath (zero nested card clutter).
 */
@Composable
fun PlaylistCoverHeroEditor(
  coverUri: String?,
  selectedStyle: PlaylistCoverStyle,
  onStyleChange: (PlaylistCoverStyle) -> Unit,
  onPickCover: (() -> Unit)?,
  onRemoveCover: (() -> Unit)? = null,
  enabled: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val haptics = rememberVibraHaptics()
  val activeShape =
    if (selectedStyle == PlaylistCoverStyle.Rounded) VibraDialogTokens.SectionShape
    else selectedStyle.shape()
  val chooseLabel =
    stringResource(
      if (coverUri == null) R.string.vibra_choose_cover else R.string.vibra_change_cover
    )

  Column(
    modifier = modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Full-width 1:1 hero cover flush with the dialog's 16 dp concentric content grid
    Box(
      modifier =
        Modifier
          .fillMaxWidth()
          .widthIn(max = 328.dp)
          .aspectRatio(1f),
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .clip(activeShape)
            .background(Color.White.copy(alpha = 0.06f), activeShape)
            .border(1.dp, VibraNoir.SurfaceStroke, activeShape)
            .then(
              if (onPickCover != null) {
                Modifier.clickable(enabled = enabled, role = Role.Button, onClickLabel = chooseLabel) {
                  haptics.press()
                  onPickCover()
                }
              } else {
                Modifier
              }
            ),
        contentAlignment = Alignment.Center,
      ) {
        if (!coverUri.isNullOrBlank()) {
          AsyncImage(
            model = coverUri,
            contentDescription = chooseLabel,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Column(
            modifier = Modifier.padding(horizontal = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              painter = painterResource(VibraIcons.GalleryEdit),
              contentDescription = null,
              tint = VibraNoir.Muted,
              modifier = Modifier.size(38.dp),
            )
            Text(
              text = chooseLabel,
              style = MaterialTheme.typography.labelLarge.copy(lineHeight = 18.sp),
              color = VibraNoir.Secondary,
              textAlign = TextAlign.Center,
              maxLines = 2,
            )
          }
        }
      }

      if (onPickCover != null) {
        Box(
          modifier =
            Modifier
              .align(Alignment.BottomEnd)
              .padding(12.dp)
              .size(42.dp)
              .clip(CircleShape)
              .background(VibraNoir.Accent, CircleShape)
              .clickable(enabled = enabled, role = Role.Button, onClickLabel = chooseLabel) {
                haptics.press()
                onPickCover()
              },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(VibraIcons.PenBold),
            contentDescription = null,
            tint = VibraNoir.OnAccent,
            modifier = Modifier.size(19.dp),
          )
        }
      }

      if (!coverUri.isNullOrBlank() && onRemoveCover != null) {
        Box(
          modifier =
            Modifier
              .align(Alignment.TopEnd)
              .padding(12.dp)
              .size(36.dp)
              .clip(CircleShape)
              .background(VibraNoir.SurfaceFallback, CircleShape)
              .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
              .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = stringResource(R.string.vibra_remove_cover),
              ) {
                haptics.press()
                onRemoveCover()
              },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(VibraIcons.Close),
            contentDescription = stringResource(R.string.vibra_remove_cover),
            tint = VibraNoir.Accent,
            modifier = Modifier.size(17.dp),
          )
        }
      }
    }

    // Scaled-up horizontal shape strip (48 dp touch targets, 26 dp shape icons)
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .semantics { selectableGroup() },
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PlaylistCoverStyle.entries.forEach { style ->
        val isSelected = style == selectedStyle
        val label = stringResource(style.label)
        Box(
          modifier =
            Modifier
              .size(50.dp)
              .clip(CircleShape)
              .background(
                if (isSelected) VibraNoir.Accent else Color.White.copy(alpha = 0.06f),
                CircleShape,
              )
              .border(
                1.dp,
                if (isSelected) Color.Transparent else VibraNoir.SurfaceStroke,
                CircleShape,
              )
              .semantics {
                contentDescription = label
                selected = isSelected
                role = Role.RadioButton
              }
              .clickable(enabled = enabled) {
                haptics.tick()
                onStyleChange(style)
              },
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier =
              Modifier
                .size(26.dp)
                .clip(
                  if (style == PlaylistCoverStyle.Rounded) adaptiveRoundedCornerShape(7.dp)
                  else style.shape()
                )
                .background(if (isSelected) VibraNoir.OnAccent else VibraNoir.Accent)
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistCoverStylePicker(
  value: PlaylistCoverStyle,
  onChange: (PlaylistCoverStyle) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(stringResource(R.string.vibra_cover_shape), style = MaterialTheme.typography.titleSmall)
    // Two even rows of six. Each 44 dp button keeps a 48 dp touch area, so the row spreads them
    // across the card instead of adding fixed gaps (that would wrap at five on a phone).
    FlowRow(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalArrangement = Arrangement.spacedBy(6.dp),
      maxItemsInEachRow = 6,
    ) {
      PlaylistCoverStyle.entries.forEach { style ->
        val label = stringResource(style.label)
        Surface(
          onClick = { onChange(style) },
          shape = androidx.compose.foundation.shape.CircleShape,
          color =
            if (value == style) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHighest,
          modifier =
            Modifier.size(44.dp).semantics {
              contentDescription = label
              selected = value == style
              role = Role.RadioButton
            },
        ) {
          Box(contentAlignment = Alignment.Center) {
            Box(
              Modifier.size(24.dp)
                .clip(
                  if (style == PlaylistCoverStyle.Rounded)
                    adaptiveRoundedCornerShape(6.dp)
                  else style.shape()
                )
                .background(MaterialTheme.colorScheme.primary)
            )
          }
        }
      }
    }
  }
}
