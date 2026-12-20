/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.interactiveLongSurface
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.motion.rememberTapBounce
import app.vibra.ui.motion.tapBounce
import app.vibra.ui.theme.VibraShapes

/**
 * The basic Vibra surface: a surface-container card with 32 dp corners (every Figma home
 * and profile block). Content decides its own padding.
 */
@Composable
fun VibraCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = app.vibra.ui.theme.LocalVibraRadii.current.glassCardShape,
    containerColor: Color = app.vibra.ui.theme.VibraTheme.colors.cardSurface,
    strokeColor: Color = app.vibra.ui.theme.VibraTheme.colors.surfaceStroke,
    content: @Composable ColumnScope.() -> Unit,
) {
    val borderMod = if (strokeColor.alpha > 0f) Modifier.border(1.dp, strokeColor, shape) else Modifier
    val cardModifier =
        when {
            onLongClick != null ->
                modifier
                    .interactiveLongSurface(shape, onLongClick, containerColor, onClick = onClick ?: {})
                    .then(borderMod)
            onClick != null ->
                modifier
                    .interactiveSurface(shape, containerColor, onClick = onClick)
                    .then(borderMod)
            else ->
                modifier
                    .clip(shape)
                    .background(containerColor)
                    .then(borderMod)
        }
    Column(modifier = cardModifier, content = content)
}

/** Any item that can appear in a cover tile / shelf. */
@Immutable
data class ShelfEntry(
    val key: String,
    val title: String,
    val subtitle: String?,
    val thumbnailUrl: String?,
    val circular: Boolean = false,
    /** A song or episode: tapping it starts playback, so its tile bounces. */
    val playable: Boolean = false,
    val kind: MediaCardKind =
        when {
            circular -> MediaCardKind.Artist
            playable -> MediaCardKind.Song
            else -> MediaCardKind.Album
        },
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

/** The tap bounce for a [ShelfEntry.playable] tile; other tiles stay still. */
@Composable
fun Modifier.entryTapBounce(entry: ShelfEntry): Modifier =
    if (entry.playable) tapBounce(rememberTapBounce()) else this

/** Centred message card for empty / error / offline states. */
@Composable
fun VibraMessageCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    VibraCard(modifier = modifier) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (action != null) Box(Modifier.padding(top = 6.dp)) { action() }
        }
    }
}
