/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.NewAction

private val LocalMenuLayout = compositionLocalOf { MediaMenuLayout.Expanded }

/**
 * Unified three-tier media popup layout:
 * 1. Top: primary media header (artwork, title, subtitle, quick play/like)
 * 2. Middle: large thumb-friendly quick-action glass tiles (stacked blur + 1 dp stroke)
 * 3. Bottom: grouped option rows inside a single stacked glass section
 */
@Composable
fun MediaMenuSheet(
  layout: MediaMenuLayout,
  header: @Composable () -> Unit,
  actions: List<NewAction>,
  modifier: Modifier = Modifier,
  rows: @Composable ColumnScope.() -> Unit,
) {
  CompositionLocalProvider(LocalMenuLayout provides layout) {
    Column(
      modifier = modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
    ) {
      Box(modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 0)) {
        header()
      }
      if (actions.isNotEmpty()) {
        MediaMenuActions(
          actions = actions,
          layout = layout,
          modifier = Modifier.vibraDialogParallax(tier = 1),
        )
      }
      val rowsScroll = rememberScrollState()
      VibraDialogSection(
        modifier = Modifier.weight(1f, fill = false).vibraDialogParallax(tier = 2),
        contentPadding = PaddingValues(vertical = 4.dp),
      ) {
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .vibraScrollEdgeFade(
                canScrollBackward = rowsScroll.canScrollBackward,
                canScrollForward = rowsScroll.canScrollForward,
              )
              .verticalScroll(rowsScroll),
          content = rows,
        )
      }
    }
  }
}

/**
 * Stacked Noir glass surface card inside dialogs & menus.
 * Inherits [LocalVibraBlurStack] so blur (`44 dp`) and dark opacity stack in ONE GPU pass,
 * bordered by `1 dp` `VibraNoir.SurfaceStroke`.
 */
@Composable
fun MenuCard(
  modifier: Modifier = Modifier,
  shape: Shape = VibraDialogTokens.SectionShape,
  content: @Composable ColumnScope.() -> Unit,
) {
  VibraDialogSection(
    modifier = modifier,
    shape = shape,
    content = content,
  )
}

/** Standard horizontal media header: concentric cover + title + subtitle + optional trailing slot (e.g. duration). */
@Composable
fun MediaMenuHeader(
  title: String,
  subtitle: String,
  artworkUrl: String?,
  layout: MediaMenuLayout,
  onPlay: (() -> Unit)?,
  modifier: Modifier = Modifier,
  artworkShape: Shape = VibraDialogTokens.BadgeShape,
  compactArtwork: Dp = 56.dp,
  onArtworkBounds: ((androidx.compose.ui.geometry.Rect) -> Unit)? = null,
  toggle: @Composable () -> Unit = {},
) {
  val compact = layout == MediaMenuLayout.Compact
  val resolvedArtworkSize = if (compact) compactArtwork.coerceAtMost(54.dp) else 56.dp
  val resolvedArtworkShape =
    if (artworkShape == CircleShape) CircleShape else VibraDialogTokens.BadgeShape

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(horizontal = 2.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    val playLabel = stringResource(R.string.play) + " " + title
    VibraArtwork(
      url = artworkUrl,
      contentDescription = if (onPlay != null) playLabel else null,
      shape = resolvedArtworkShape,
      modifier =
        Modifier
          .size(resolvedArtworkSize)
          .border(1.dp, VibraNoir.SurfaceStroke, resolvedArtworkShape)
          .then(
            if (onArtworkBounds != null) {
              Modifier.onGloballyPositioned { coords -> onArtworkBounds(coords.boundsInRoot()) }
            } else {
              Modifier
            }
          )
          .then(
            if (onPlay != null) {
              Modifier.clickable(role = Role.Button, onClickLabel = playLabel, onClick = onPlay)
            } else {
              Modifier
            }
          ),
    )

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Text(
        text = title,
        fontSize = 18.sp,
        lineHeight = 23.sp,
        style =
          LocalTextStyle.current.copy(
            lineHeightStyle =
              LineHeightStyle(
                LineHeightStyle.Alignment.Center,
                LineHeightStyle.Trim.FirstLineTop,
              )
          ),
        fontWeight = FontWeight.SemiBold,
        color = VibraNoir.Accent,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (subtitle.isNotBlank()) {
        Text(
          text = subtitle,
          fontSize = 14.sp,
          lineHeight = 18.sp,
          color = VibraNoir.Muted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    toggle()
  }
}

@Composable
fun MediaMenuToggle(selected: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
  val haptics = rememberVibraHaptics()
  val bg = if (selected) VibraNoir.Accent else Color.White.copy(alpha = 0.08f)
  val tint = if (selected) VibraNoir.OnAccent else VibraNoir.Accent
  val stroke = if (selected) Color.Transparent else VibraNoir.SurfaceStroke
  Box(
    modifier =
      Modifier
        .size(40.dp)
        .clip(CircleShape)
        .background(bg, CircleShape)
        .border(1.dp, stroke, CircleShape)
        .clickable(role = Role.Button) {
          haptics.toggle(!selected)
          onClick()
        },
    contentAlignment = Alignment.Center,
  ) {
    CompositionLocalProvider(LocalContentColor provides tint) {
      icon()
    }
  }
}

/**
 * Large, thumb-friendly quick-action tiles directly below the media header.
 * Each tile stacks its own blur (`44 dp`) and dark surface opacity + `1 dp` border over the shell.
 */
@Composable
fun MediaMenuActions(
  actions: List<NewAction>,
  layout: MediaMenuLayout,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth().height(IntrinsicSize.Max),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    actions.forEach { action ->
      val label =
        when (action.id) {
          MenuActionId.PlayNext -> stringResource(R.string.vibra_menu_next)
          MenuActionId.Enqueue -> stringResource(R.string.vibra_menu_queue)
          MenuActionId.Playlist -> stringResource(R.string.vibra_menu_playlist)
          MenuActionId.Download ->
            stringResource(
              if (action.selected) R.string.vibra_menu_downloaded
              else R.string.vibra_menu_download
            )
          MenuActionId.Radio -> stringResource(R.string.vibra_menu_radio)
          MenuActionId.Shuffle -> stringResource(R.string.vibra_menu_shuffle)
          MenuActionId.Search -> stringResource(R.string.vibra_menu_search)
          else -> action.text
        }
      VibraDialogQuickActionTile(
        label = label,
        onClick = action.onClick,
        selected = action.selected,
        enabled = action.enabled,
        modifier = Modifier.weight(1f).fillMaxHeight(),
        icon = {
          when (action.id) {
            MenuActionId.Enqueue ->
              Icon(painterResource(R.drawable.playlist_add), null, Modifier.size(22.dp))
            MenuActionId.Playlist -> Icon(Icons.Rounded.AddBox, null, Modifier.size(22.dp))
            else -> action.icon()
          }
        },
      )
    }
  }
}

/** Rows inherit one stacked glass section. No row owns an extra live blur pass. */
@Composable
fun MediaMenuActionRows(actions: List<NewAction>, modifier: Modifier = Modifier) {
  Column(modifier) {
    actions.forEach { action ->
      MediaMenuRow(
        headlineContent = { Text(action.text) },
        leadingContent = action.icon,
        modifier =
          Modifier.clickable(
            enabled = action.enabled,
            role = Role.Button,
            onClickLabel = action.text,
            onClick = action.onClick,
          ),
      )
    }
  }
}

@Composable
fun MediaMenuRow(
  headlineContent: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  leadingContent: (@Composable () -> Unit)? = null,
  leadingSize: Dp = 20.dp,
  trailingContent: (@Composable () -> Unit)? = null,
  supportingContent: (@Composable () -> Unit)? = null,
  overlineContent: (@Composable () -> Unit)? = null,
  colors: ListItemColors = ListItemDefaults.colors(),
  tonalElevation: Dp = 0.dp,
  shadowElevation: Dp = 0.dp,
) {
  val compact = LocalMenuLayout.current == MediaMenuLayout.Compact
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = VibraDialogTokens.RowInset, vertical = 1.dp)
        .clip(VibraDialogTokens.RowShape)
        .background(if (pressed) Color.White.copy(alpha = 0.06f) else Color.Transparent)
        .then(modifier)
        .heightIn(min = if (compact) 46.dp else VibraDialogTokens.RowMinHeight)
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    leadingContent?.let {
      CompositionLocalProvider(LocalContentColor provides VibraNoir.Muted) {
        Box(Modifier.size(leadingSize), contentAlignment = Alignment.Center) { it() }
      }
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      overlineContent?.invoke()
      CompositionLocalProvider(LocalContentColor provides VibraNoir.Accent) {
        ProvideTextStyle(
          MaterialTheme.typography.bodyLarge.copy(
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            color = VibraNoir.Accent,
          )
        ) {
          headlineContent()
        }
      }
      supportingContent?.let {
        CompositionLocalProvider(LocalContentColor provides VibraNoir.Secondary) {
          ProvideTextStyle(
            MaterialTheme.typography.bodySmall.copy(
              fontSize = 12.sp,
              lineHeight = 16.sp,
              color = VibraNoir.Secondary,
            )
          ) {
            it()
          }
        }
      }
    }
    trailingContent?.invoke()
  }
}

@Composable
fun MediaMenuNavigationRow(onArtist: (() -> Unit)?, onAlbum: (() -> Unit)?) {
  if (onArtist == null && onAlbum == null) return
  MediaMenuRow(
    headlineContent = { Text(stringResource(R.string.vibra_menu_go_to)) },
    leadingContent = { Icon(painterResource(R.drawable.arrow_forward), null, Modifier.size(20.dp)) },
    trailingContent = {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (onArtist != null) VibraDialogPillBadge(stringResource(R.string.vibra_menu_artist), onClick = onArtist)
        if (onAlbum != null) VibraDialogPillBadge(stringResource(R.string.vibra_menu_album), onClick = onAlbum)
      }
    },
  )
}

fun mediaQuickActions(actions: List<NewAction>, kind: MediaMenuKind): List<NewAction> =
  quickActionIds(kind).mapNotNull { id -> actions.firstOrNull { it.id == id } }

fun mediaRemainingActions(actions: List<NewAction>, quick: List<NewAction>): List<NewAction> =
  actions
    .filter { it.id != MenuActionId.Play && it !in quick }
    .distinctBy { if (it.id == MenuActionId.Other) it else it.id }
