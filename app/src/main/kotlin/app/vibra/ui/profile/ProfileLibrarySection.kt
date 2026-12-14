/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.profile

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable as foundationClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.vibra.domain.settings.rememberMutableVibraSetting
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.library.LikedShelfItemId
import app.vibra.library.PinnedItemKind
import app.vibra.library.PinnedPlaylistsKey
import app.vibra.library.PinnedShelfEntry
import app.vibra.library.PinnedTileGeometry
import app.vibra.library.PinnedTileSize
import app.vibra.library.PlacedPinnedTile
import app.vibra.library.ProfilePinnedShelfCustomizedKey
import app.vibra.library.ProfilePinnedShelfKey
import app.vibra.library.decodePinnedPlaylists
import app.vibra.library.decodePinnedShelf
import app.vibra.library.defaultPinnedShelf
import app.vibra.library.encodePinnedShelf
import app.vibra.library.layoutPinnedShelf
import app.vibra.library.moveShelfItem
import app.vibra.library.pinShelfItem
import app.vibra.library.setShelfItemSize
import app.vibra.library.shouldShowPinnedSection
import app.vibra.library.unpinShelfItem
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.RowBackground
import app.vibra.ui.components.RowDurationText
import app.vibra.ui.components.RowSubtitleText
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraDialogDivider
import app.vibra.ui.components.VibraDialogMediaHeader
import app.vibra.ui.components.VibraDialogOptionRow
import app.vibra.ui.components.VibraDialogQuickActionTile
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogSheet
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraModalEntry
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraRow
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.VibraTrackSubtitleRow
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.library.LibraryData
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.clickable
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.utils.makeTimeString

internal enum class ProfileLibraryFilter {
    All,
    Playlists,
    Albums,
    Artists,
    SavedSongs,
}

@Immutable
internal data class ShelfTarget(
    val kind: PinnedItemKind,
    val id: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
    val localItem: LocalItem?,
) {
    val stableKey: String
        get() = "${kind.wire}:$id"
}

@Immutable
internal data class ResolvedPinnedTile(
    val entry: PinnedShelfEntry,
    val target: ShelfTarget,
)

@Stable
internal class PinnedShelfController(
    val entries: List<PinnedShelfEntry>,
    val placedTiles: List<PlacedPinnedTile<ResolvedPinnedTile>>,
    val customized: Boolean,
    private val commit: (List<PinnedShelfEntry>) -> Unit,
) {
    fun entryFor(kind: PinnedItemKind, id: String): PinnedShelfEntry? {
        val key = "${kind.wire}:$id"
        return entries.firstOrNull { it.stableKey == key }
    }

    fun indexOf(kind: PinnedItemKind, id: String): Int {
        val key = "${kind.wire}:$id"
        return entries.indexOfFirst { it.stableKey == key }
    }

    fun isPinned(kind: PinnedItemKind, id: String): Boolean = entryFor(kind, id) != null

    fun pin(kind: PinnedItemKind, id: String, size: PinnedTileSize = PinnedTileSize.Compact) {
        commit(pinShelfItem(entries, kind, id, size))
    }

    fun unpin(kind: PinnedItemKind, id: String) {
        commit(unpinShelfItem(entries, kind, id))
    }

    fun setSize(kind: PinnedItemKind, id: String, size: PinnedTileSize) {
        commit(setShelfItemSize(entries, kind, id, size))
    }

    fun moveEarlier(kind: PinnedItemKind, id: String) {
        commit(moveShelfItem(entries, kind, id, delta = -1))
    }

    fun moveLater(kind: PinnedItemKind, id: String) {
        commit(moveShelfItem(entries, kind, id, delta = 1))
    }
}

@Composable
internal fun rememberPinnedShelfController(library: LibraryData): PinnedShelfController {
    var rawShelf by rememberMutableVibraSetting(ProfilePinnedShelfKey, defaultValue = "")
    var customized by rememberMutableVibraSetting(ProfilePinnedShelfCustomizedKey, defaultValue = false)
    val legacyPinnedRaw by rememberVibraSetting(PinnedPlaylistsKey, defaultValue = "")

    val likedTitle = stringResource(R.string.liked)
    val likedSubtitle = pluralStringResource(R.plurals.n_song, library.likedCount, library.likedCount)
    val artistLabel = stringResource(R.string.vibra_search_kind_artist)

    val playlistById = remember(library.playlists) { library.playlists.associateBy { it.id } }
    val albumById = remember(library.albums) { library.albums.associateBy { it.id } }
    val artistById = remember(library.artists) { library.artists.associateBy { it.id } }

    val decoded = remember(rawShelf) { decodePinnedShelf(rawShelf) }
    val legacyPinnedIds = remember(legacyPinnedRaw) { decodePinnedPlaylists(legacyPinnedRaw) }

    val activeEntries =
        remember(decoded, customized, library.playlists, library.albums, library.artists, library.likedCount, legacyPinnedIds) {
            if (!customized && decoded.isEmpty()) {
                defaultPinnedShelf(
                    playlistIds = library.playlists.map { it.id },
                    albumIds = library.albums.map { it.id },
                    artistIds = library.artists.map { it.id },
                    hasLikedSongs = library.likedCount > 0,
                    legacyPinnedPlaylistIds = legacyPinnedIds,
                )
            } else {
                decoded
            }
        }

    // Resolve each entry against live library entities (deleted items are dropped safely).
    val resolved =
        activeEntries.mapNotNull { entry ->
            when (entry.kind) {
                PinnedItemKind.Playlist -> {
                    val playlist = playlistById[entry.id] ?: return@mapNotNull null
                    ResolvedPinnedTile(
                        entry = entry,
                        target =
                            ShelfTarget(
                                kind = PinnedItemKind.Playlist,
                                id = playlist.id,
                                title = playlist.playlist.name,
                                subtitle = pluralStringResource(R.plurals.n_song, playlist.songCount, playlist.songCount),
                                artworkUrl = playlist.thumbnails.firstOrNull(),
                                localItem = playlist,
                            ),
                    )
                }

                PinnedItemKind.Album -> {
                    val album = albumById[entry.id] ?: return@mapNotNull null
                    val artistsText = album.artists.joinToString { it.name }.ifBlank { stringResource(R.string.vibra_detail_album) }
                    ResolvedPinnedTile(
                        entry = entry,
                        target =
                            ShelfTarget(
                                kind = PinnedItemKind.Album,
                                id = album.id,
                                title = album.album.title,
                                subtitle = artistsText,
                                artworkUrl = album.album.thumbnailUrl,
                                localItem = album,
                            ),
                    )
                }

                PinnedItemKind.Artist -> {
                    val artist = artistById[entry.id] ?: return@mapNotNull null
                    val subtitle =
                        if (artist.songCount > 0) {
                            pluralStringResource(R.plurals.n_song, artist.songCount, artist.songCount)
                        } else {
                            artistLabel
                        }
                    ResolvedPinnedTile(
                        entry = entry,
                        target =
                            ShelfTarget(
                                kind = PinnedItemKind.Artist,
                                id = artist.id,
                                title = artist.artist.name,
                                subtitle = subtitle,
                                artworkUrl = artist.artist.thumbnailUrl,
                                localItem = artist,
                            ),
                    )
                }

                PinnedItemKind.Liked -> {
                    if (library.likedCount <= 0) return@mapNotNull null
                    ResolvedPinnedTile(
                        entry = entry,
                        target =
                            ShelfTarget(
                                kind = PinnedItemKind.Liked,
                                id = LikedShelfItemId,
                                title = likedTitle,
                                subtitle = likedSubtitle,
                                artworkUrl = VibraLikedSongsCoverUri,
                                localItem = null,
                            ),
                    )
                }
            }
        }

    // Keep entries aligned with live resolved entries when persisting mutations so stale deleted IDs don't linger.
    val liveEntries = remember(resolved) { resolved.map { it.entry } }
    val placedTiles = remember(resolved) { layoutPinnedShelf(resolved) { it.entry } }

    return remember(liveEntries, placedTiles, customized) {
        PinnedShelfController(
            entries = liveEntries,
            placedTiles = placedTiles,
            customized = customized,
            commit = { updated ->
                customized = true
                rawShelf = encodePinnedShelf(updated)
            },
        )
    }
}

private fun Modifier.statsLowerLayer(
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
): Modifier =
    this.graphicsLayer {
        val exit = lowerExitProgress()
        val dim = contentDimAlpha()
        if (exit <= 0.001f) {
            translationY = 0f
            alpha = dim
        } else {
            val eased = 1f - (1f - exit) * (1f - exit)
            translationY = 96.dp.toPx() * eased
            alpha = (dim * (1f - exit * 1.35f).coerceIn(0f, 1f))
        }
    }

internal fun LazyGridScope.profilePinnedShelfSection(
    shelf: PinnedShelfController,
    pinnedEditMode: Boolean,
    onTogglePinnedEditMode: () -> Unit,
    onEnterPinnedEditMode: () -> Unit,
    enabled: Boolean,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    viewportWidth: Dp,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    onOpenTarget: (ShelfTarget) -> Unit,
    onOpenContextModal: (ShelfTarget) -> Unit,
) {
    // Completely hide the Pinned section (0.dp, zero orphan header or placeholder) when empty.
    if (!shouldShowPinnedSection(shelf.placedTiles.size)) return

    item(key = "profile_pinned_hdr", span = { GridItemSpan(2) }, contentType = "section_header") {
        val haptics = rememberVibraHaptics()
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .padding(top = 26.dp, bottom = 12.dp)
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            VibraSectionHeader(
                title = stringResource(R.string.vibra_profile_pinned_title),
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(
                            if (pinnedEditMode) VibraNoir.Accent else VibraNoir.Surface,
                            CircleShape,
                        )
                        .border(
                            width = 1.dp,
                            color = if (pinnedEditMode) Color.Transparent else VibraNoir.SurfaceStroke,
                            shape = CircleShape,
                        )
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClick = {
                                haptics.tick()
                                onTogglePinnedEditMode()
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (pinnedEditMode) R.string.vibra_profile_pinned_done else R.string.edit),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    color = if (pinnedEditMode) VibraNoir.OnAccent else VibraNoir.Accent,
                    maxLines = 1,
                )
            }
        }
    }

    val totalEntries = shelf.entries.size
    val fullRowWidth = (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp)
    val colWidth = ((fullRowWidth - 10.dp) / 2f).coerceAtLeast(100.dp)

    items(
        items = shelf.placedTiles,
        key = { placed -> "pinned_${placed.entry.stableKey}" },
        span = { placed -> GridItemSpan(placed.effectiveSpan) },
        contentType = { "pinned_tile" },
    ) { placed ->
        val target = placed.item.target
        val tileWidth = if (placed.effectiveSpan == 2) fullRowWidth else colWidth
        val targetHeightDp =
            PinnedTileGeometry.resolveTileHeightDp(
                size = placed.entry.size,
                effectiveSpan = placed.effectiveSpan,
                tileWidthDp = tileWidth.value,
            ).dp
        val animatedHeight by animateDpAsState(
            targetValue = targetHeightDp,
            animationSpec = VibraMotion.screen(),
            label = "pinnedTileHeight_${placed.entry.stableKey}",
        )
        val safeHeight =
            PinnedTileGeometry
                .clampHeightForWidth(tileWidth.value, animatedHeight.value)
                .dp

        PinnedShelfTile(
            placed = placed,
            target = target,
            totalEntries = totalEntries,
            tileHeight = safeHeight,
            isWideLayout = placed.effectiveSpan == 2,
            editMode = pinnedEditMode,
            enabled = enabled,
            onClick = {
                if (!pinnedEditMode) {
                    onOpenTarget(target)
                }
            },
            onLongClick = {
                if (!pinnedEditMode) {
                    onEnterPinnedEditMode()
                }
            },
            onToggleSize = {
                val nextSize = PinnedTileGeometry.toggleSize(placed.entry.size)
                shelf.setSize(placed.entry.kind, placed.entry.id, nextSize)
            },
            onSetSize = { targetSize ->
                if (placed.entry.size != targetSize) {
                    shelf.setSize(placed.entry.kind, placed.entry.id, targetSize)
                }
            },
            onMoveEarlier = { shelf.moveEarlier(placed.entry.kind, placed.entry.id) },
            onMoveLater = { shelf.moveLater(placed.entry.kind, placed.entry.id) },
            onUnpin = { shelf.unpin(placed.entry.kind, placed.entry.id) },
            onOpenMore = { onOpenContextModal(target) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .padding(bottom = 10.dp)
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress),
        )
    }
}

/**
 * Unified Pinned Shelf tile keeping a single Compose slot (`contentType = "pinned_tile"`) across
 * `Compact (1x1)` and `Wide (2x1)` layouts so height & placement animate seamlessly in-place.
 *
 * All in-place edit controls are scroll-safe (tap pills + horizontal-only drag resize inside the
 * control bar with `systemGestureExclusion()`, never intercepting `LazyVerticalGrid` vertical scroll).
 */
@Composable
private fun PinnedShelfTile(
    placed: PlacedPinnedTile<ResolvedPinnedTile>,
    target: ShelfTarget,
    totalEntries: Int,
    tileHeight: Dp,
    isWideLayout: Boolean,
    editMode: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSize: () -> Unit,
    onSetSize: (PinnedTileSize) -> Unit,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    onUnpin: () -> Unit,
    onOpenMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !editMode) 0.965f else if (editMode) 0.985f else 1f,
        animationSpec = VibraMotion.press(),
        label = "pinnedTileScale",
    )
    val editStrokeColor = if (editMode) Color.White.copy(alpha = 0.42f) else VibraNoir.SurfaceStroke

    Box(
        modifier =
            modifier
                .height(tileHeight)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(
                    if (isWideLayout || target.kind == PinnedItemKind.Artist) {
                        Modifier.vibraGlassCard(shape = cardShape, stroke = editStrokeColor)
                    } else {
                        Modifier
                            .clip(cardShape)
                            .background(Color(0xFF202024), cardShape)
                    },
                )
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    expansionShape = cardShape,
                    onClick = {
                        if (editMode) {
                            haptics.tick()
                            onToggleSize()
                        } else {
                            haptics.press()
                            onClick()
                        }
                    },
                    onLongClick = {
                        haptics.longPress()
                        onLongClick()
                    },
                ),
    ) {
        if (isWideLayout) {
            PinnedWideTileBody(target = target)
        } else {
            PinnedCompactTileBody(target = target, cardShape = cardShape, strokeColor = editStrokeColor)
        }

        // Scroll-safe in-place edit overlay (tap controls + horizontal-only drag resize pill)
        AnimatedVisibility(
            visible = editMode,
            enter = fadeIn(VibraMotion.screen()),
            exit = fadeOut(VibraMotion.screen()),
            modifier = Modifier.fillMaxSize(),
        ) {
            val density = LocalDensity.current
            val resizeThresholdPx = with(density) { 24.dp.toPx() }
            val canMoveEarlier = placed.userIndex > 0
            val canMoveLater = placed.userIndex in 0 until (totalEntries - 1)
            val resizeCd = stringResource(R.string.vibra_profile_pinned_resize_cd)
            val unpinCd = stringResource(R.string.vibra_profile_unpin_from_shelf)
            val moreCd = stringResource(R.string.vibra_more_actions)
            val moveEarlierCd = stringResource(R.string.vibra_profile_move_earlier)
            val moveLaterCd = stringResource(R.string.vibra_profile_move_later)

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.34f))
                        .padding(8.dp),
            ) {
                // Top-end quick actions: More options + Unpin
                Row(
                    modifier = Modifier.align(Alignment.TopEnd),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PinnedInlineIconChip(
                        icon = VibraIcons.MenuDots,
                        contentDescription = moreCd,
                        onClick = {
                            haptics.tick()
                            onOpenMore()
                        },
                    )
                    PinnedInlineIconChip(
                        icon = VibraIcons.Close,
                        contentDescription = unpinCd,
                        containerColor = VibraNoir.Danger.copy(alpha = 0.90f),
                        iconTint = Color(0xFF1A0909),
                        onClick = {
                            haptics.tick()
                            onUnpin()
                        },
                    )
                }

                // Bottom-center scroll-safe control bar: reorder arrows + horizontal-drag/tap resize pill
                Row(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (totalEntries > 1) {
                        PinnedInlineIconChip(
                            icon = VibraIcons.Back,
                            contentDescription = moveEarlierCd,
                            enabled = canMoveEarlier,
                            onClick = {
                                haptics.tick()
                                onMoveEarlier()
                            },
                        )
                    }

                    // Primary resize pill: tap toggles 1x1 <-> 2x1; horizontal drag expands/compacts
                    // without ever conflicting with LazyVerticalGrid vertical scroll or edge Back gesture.
                    val sizeLabel =
                        if (placed.entry.size == PinnedTileSize.Wide) "2×1" else "1×1"
                    Row(
                        modifier =
                            Modifier
                                .systemGestureExclusion()
                                .clip(CircleShape)
                                .background(Color(0xE61C1C20), CircleShape)
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                .pointerInput(placed.entry.stableKey, placed.entry.size) {
                                    var accumX = 0f
                                    var triggered = false
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            accumX = 0f
                                            triggered = false
                                        },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            if (!triggered) {
                                                accumX += dragAmount
                                                if (accumX >= resizeThresholdPx) {
                                                    triggered = true
                                                    haptics.tick()
                                                    onSetSize(PinnedTileSize.Wide)
                                                } else if (accumX <= -resizeThresholdPx) {
                                                    triggered = true
                                                    haptics.tick()
                                                    onSetSize(PinnedTileSize.Compact)
                                                }
                                            }
                                        },
                                    )
                                }
                                .clickable(
                                    role = Role.Button,
                                    onClick = {
                                        haptics.tick()
                                        onToggleSize()
                                    },
                                )
                                .semantics { contentDescription = resizeCd }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TileFormatGlyph(wide = placed.entry.size == PinnedTileSize.Wide)
                        Text(
                            text = sizeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = VibraNoir.Accent,
                            maxLines = 1,
                        )
                    }

                    if (totalEntries > 1) {
                        PinnedInlineIconChip(
                            icon = VibraIcons.ChevronRight,
                            contentDescription = moveLaterCd,
                            enabled = canMoveLater,
                            onClick = {
                                haptics.tick()
                                onMoveLater()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedInlineIconChip(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    containerColor: Color = Color(0xE61C1C20),
    iconTint: Color = VibraNoir.Accent,
) {
    Box(
        modifier =
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(containerColor.copy(alpha = if (enabled) containerColor.alpha else 0.45f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = if (enabled) 0.24f else 0.10f), CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = iconTint.copy(alpha = if (enabled) 1f else 0.36f),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun PinnedCompactTileBody(
    target: ShelfTarget,
    cardShape: Shape,
    strokeColor: Color,
) {
    if (target.kind == PinnedItemKind.Artist) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        ) {
            val resolvedArtistArtwork =
                app.vibra.ui.components.rememberEnrichedArtworkUrl(
                    entityKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(target.id),
                    fallbackUrl = target.artworkUrl,
                    lookupAlias = app.vibra.metadata.MetadataNormalization.artistLookupAlias(target.title),
                )
            VibraArtwork(
                url = resolvedArtistArtwork,
                shape = CircleShape,
                sizePx = 360,
                fallbackIcon = VibraIcons.User,
                modifier =
                    Modifier
                        .fillMaxWidth(0.56f)
                        .aspectRatio(1f)
                        .border(1.dp, VibraNoir.SurfaceStroke, CircleShape),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = target.subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                    color = VibraNoir.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val resolvedCompactArtwork =
            if (target.kind == PinnedItemKind.Album) {
                app.vibra.ui.components.rememberEnrichedArtworkUrl(
                    entityKey = app.vibra.metadata.MetadataNormalization.albumEntityKey(target.id),
                    fallbackUrl = target.artworkUrl,
                    lookupAlias = app.vibra.metadata.MetadataNormalization.albumLookupAlias(target.subtitle, target.title),
                )
            } else {
                target.artworkUrl
            }
        VibraArtwork(
            url = resolvedCompactArtwork,
            shape = RectangleShape,
            contentDescription = target.title,
            sizePx = 480,
            fallbackIcon = target.kind.fallbackIconRes,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(PinnedCompactScrim),
        )
        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painter = painterResource(target.kind.badgeIconRes),
                    contentDescription = null,
                    tint = VibraNoir.Accent.copy(alpha = 0.88f),
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (target.subtitle.isNotBlank()) {
                Text(
                    text = target.subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                    color = VibraNoir.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .border(1.dp, strokeColor, cardShape),
        )
    }
}

@Composable
private fun PinnedWideTileBody(
    target: ShelfTarget,
) {
    val radii = LocalVibraRadii.current
    val thumbShape: Shape =
        if (target.kind == PinnedItemKind.Artist) {
            CircleShape
        } else {
            radii.glassThumbShape
        }

    Box(modifier = Modifier.fillMaxSize()) {
        // Subtle ambient cover wash behind a high-contrast dark scrim (zero live blur, 100% GPU cheap).
        if (!target.artworkUrl.isNullOrBlank()) {
            VibraArtwork(
                url = target.artworkUrl,
                shape = RectangleShape,
                sizePx = SmallArtworkPx,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.22f },
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(PinnedWideScrim),
            )
        }

        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VibraArtwork(
                url = target.artworkUrl,
                shape = thumbShape,
                contentDescription = target.title,
                sizePx = 360,
                fallbackIcon = target.kind.fallbackIconRes,
                modifier =
                    Modifier
                        .size(80.dp)
                        .border(1.dp, VibraNoir.SurfaceStroke, thumbShape),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        painter = painterResource(target.kind.badgeIconRes),
                        contentDescription = null,
                        tint = VibraNoir.Muted,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = target.kind.displayLabel(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = VibraNoir.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, lineHeight = 21.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (target.subtitle.isNotBlank()) {
                    Text(
                        text = target.subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        color = VibraNoir.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Icon(
                painter = painterResource(VibraIcons.ChevronRight),
                contentDescription = null,
                tint = VibraNoir.Secondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Floating dark-glass category filter bar displayed above the floating Dock once the Library
 * section covers at least `1/3` of the usable viewport.
 */
@Composable
internal fun ProfileFloatingLibraryFilterBar(
    selectedFilter: ProfileLibraryFilter,
    onSelectFilter: (ProfileLibraryFilter) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val filters =
        remember {
            listOf(
                ProfileLibraryFilter.All to R.string.vibra_filter_all,
                ProfileLibraryFilter.Playlists to R.string.playlists,
                ProfileLibraryFilter.Albums to R.string.albums,
                ProfileLibraryFilter.Artists to R.string.artists,
                ProfileLibraryFilter.SavedSongs to R.string.vibra_profile_saved_songs,
            )
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = VibraDimens.Gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        filters.forEach { (filter, labelRes) ->
            VibraChip(
                label = stringResource(labelRes),
                selected = selectedFilter == filter,
                onClick = { if (enabled) onSelectFilter(filter) },
                useRealBlur = true,
                enabled = enabled,
                useTickHaptic = true,
            )
        }
    }
}

/**
 * Compact dark-glass Create (`+`) button right-aligned on the "Library" section header row.
 * Smoothly fades and scales out in `graphicsLayer` in sync with TopBar `Edit -> Create` morph
 * (`headerSwapProgress: 0f -> 1f`), disabling hit-testing and semantics below alpha 0.15f.
 */
@Composable
private fun LibraryInlineCreateButton(
    headerSwapProgress: () -> Float,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val interactive by remember(headerSwapProgress, enabled) {
        derivedStateOf {
            ProfileScrollLogic.isInlineCreateInteractive(
                headerSwapProgress = headerSwapProgress(),
                enabled = enabled,
            )
        }
    }
    val label = stringResource(R.string.vibra_menu_create)
    val fill = if (pressed && interactive) colors.tappedSurface else colors.surface

    Row(
        modifier =
            modifier
                .graphicsLayer {
                    val p = headerSwapProgress()
                    val a = ProfileScrollLogic.inlineCreateButtonAlpha(p)
                    val s = ProfileScrollLogic.inlineCreateButtonScale(p)
                    alpha = a
                    scaleX = s
                    scaleY = s
                }
                .vibraPressScale(pressed && interactive, VibraPressScale.Card)
                .clip(CircleShape)
                .background(fill, CircleShape)
                .border(1.dp, colors.surfaceStroke, CircleShape)
                .then(
                    if (interactive) {
                        Modifier.foundationClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                onClick()
                            },
                        )
                    } else {
                        Modifier.clearAndSetSemantics {}
                    },
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            painter = painterResource(VibraIcons.Add),
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
            maxLines = 1,
        )
    }
}

internal fun LazyGridScope.profileLibraryBrowserSection(
    library: LibraryData,
    shelf: PinnedShelfController,
    selectedFilter: ProfileLibraryFilter,
    onSelectFilter: (ProfileLibraryFilter) -> Unit,
    enabled: Boolean,
    headerSwapProgress: () -> Float = { 0f },
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    metaSizeSpec: FiniteAnimationSpec<IntSize>,
    navController: NavController,
    actions: VibraItemActions,
    onCreatePlaylist: () -> Unit,
    onLongPressItem: (ShelfTarget) -> Unit,
) {
    // Section B Header with compact dark-glass Create (+) shortcut that hands off smoothly
    // to the TopBar `Edit -> Create` morph (`headerSwapProgress: 0f -> 1f`).
    item(key = "profile_lib_hdr", span = { GridItemSpan(2) }, contentType = "section_header") {
        val showInlineCreate = !(library.isEmpty && library.isLoaded)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .padding(top = 26.dp, bottom = 10.dp)
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            VibraSectionHeader(
                title = stringResource(R.string.vibra_your_library),
                modifier = Modifier.weight(1f),
            )
            if (showInlineCreate) {
                LibraryInlineCreateButton(
                    headerSwapProgress = headerSwapProgress,
                    enabled = enabled,
                    onClick = onCreatePlaylist,
                )
            }
        }
    }

    // Smooth non-clipping category context strip so switching away from `All` never snaps rows upward.
    item(key = "profile_lib_active_meta", span = { GridItemSpan(2) }, contentType = "filter_meta") {
        val metaFadeIn = VibraMotion.fadeDefault<Float>()
        val metaFadeOut = VibraMotion.fadeFast<Float>()
        AnimatedContent(
            targetState = selectedFilter,
            transitionSpec = {
                (fadeIn(metaFadeIn) togetherWith fadeOut(metaFadeOut))
                    .using(SizeTransform(clip = false) { _, _ -> metaSizeSpec })
            },
            label = "profileLibraryCategoryMeta",
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress),
        ) { filter ->
            if (filter == ProfileLibraryFilter.All) {
                Spacer(Modifier.height(0.dp))
            } else {
                val (labelRes, count) =
                    when (filter) {
                        ProfileLibraryFilter.Playlists -> R.string.playlists to library.playlists.size
                        ProfileLibraryFilter.Albums -> R.string.albums to library.albums.size
                        ProfileLibraryFilter.Artists -> R.string.artists to library.artists.size
                        ProfileLibraryFilter.SavedSongs -> R.string.vibra_profile_saved_songs to library.likedSongs.size
                        ProfileLibraryFilter.All -> R.string.vibra_filter_all to 0
                    }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${stringResource(labelRes)} · $count",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                        color = VibraNoir.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (library.isEmpty && library.isLoaded) {
        item(key = "profile_lib_all_empty", span = { GridItemSpan(2) }, contentType = "empty_card") {
            VibraMessageCard(
                title = stringResource(R.string.vibra_your_library),
                body = stringResource(R.string.vibra_library_empty),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = itemFadeSpec,
                            placementSpec = itemPlacementSpec,
                            fadeOutSpec = itemFadeSpec,
                        )
                        .statsLowerLayer(contentDimAlpha, lowerExitProgress),
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        VibraPrimaryWhiteButton(
                            text = stringResource(R.string.vibra_menu_create),
                            height = 46.dp,
                            onClick = onCreatePlaylist,
                        )
                        VibraGlassPillButton(
                            text = stringResource(R.string.settings),
                            icon = VibraIcons.Settings,
                            height = 46.dp,
                            useRealBlur = false,
                            onClick = { navController.navigate("settings") },
                        )
                    }
                },
            )
        }
        return
    }

    when (selectedFilter) {
        ProfileLibraryFilter.All -> {
            val playlistsPreview = if (library.playlists.size > AllModeSectionPreviewLimit) library.playlists.take(AllModeSectionPreviewLimit) else library.playlists
            val albumsPreview = if (library.albums.size > AllModeSectionPreviewLimit) library.albums.take(AllModeSectionPreviewLimit) else library.albums
            val artistsPreview = if (library.artists.size > AllModeSectionPreviewLimit) library.artists.take(AllModeSectionPreviewLimit) else library.artists
            val songsPreview = if (library.likedSongs.size > AllModeSongsPreviewLimit) library.likedSongs.take(AllModeSongsPreviewLimit) else library.likedSongs

            if (playlistsPreview.isNotEmpty()) {
                profileSubSectionHeader(
                    key = "all_pl_hdr",
                    titleRes = R.string.playlists,
                    topPadding = 2.dp,
                    actionCount = library.playlists.size.takeIf { it > playlistsPreview.size },
                    onAction = { onSelectFilter(ProfileLibraryFilter.Playlists) },
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                )
                profilePlaylistRows(
                    playlists = playlistsPreview,
                    shelf = shelf,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    navController = navController,
                    onLongPress = onLongPressItem,
                )
            }

            if (albumsPreview.isNotEmpty()) {
                profileSubSectionHeader(
                    key = "all_al_hdr",
                    titleRes = R.string.albums,
                    topPadding = if (playlistsPreview.isEmpty()) 2.dp else 22.dp,
                    actionCount = library.albums.size.takeIf { it > albumsPreview.size },
                    onAction = { onSelectFilter(ProfileLibraryFilter.Albums) },
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                )
                profileAlbumRows(
                    albums = albumsPreview,
                    shelf = shelf,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    navController = navController,
                    onLongPress = onLongPressItem,
                )
            }

            if (artistsPreview.isNotEmpty()) {
                profileSubSectionHeader(
                    key = "all_ar_hdr",
                    titleRes = R.string.artists,
                    topPadding = if (playlistsPreview.isEmpty() && albumsPreview.isEmpty()) 2.dp else 22.dp,
                    actionCount = library.artists.size.takeIf { it > artistsPreview.size },
                    onAction = { onSelectFilter(ProfileLibraryFilter.Artists) },
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                )
                profileArtistRows(
                    artists = artistsPreview,
                    shelf = shelf,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    navController = navController,
                    onLongPress = onLongPressItem,
                )
            }

            if (songsPreview.isNotEmpty()) {
                profileSubSectionHeader(
                    key = "all_songs_hdr",
                    titleRes = R.string.vibra_profile_saved_songs,
                    topPadding = if (playlistsPreview.isEmpty() && albumsPreview.isEmpty() && artistsPreview.isEmpty()) 2.dp else 22.dp,
                    actionCount = library.likedSongs.size.takeIf { it > songsPreview.size },
                    onAction = { onSelectFilter(ProfileLibraryFilter.SavedSongs) },
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                )
                profileSavedSongRows(
                    songs = songsPreview,
                    allSongsForPlayback = library.likedSongs,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    actions = actions,
                )
            }

            // Utility shortcuts preserving direct reachability for Downloads, History & Device music
            profileUtilityShortcutsSection(
                enabled = enabled,
                contentDimAlpha = contentDimAlpha,
                lowerExitProgress = lowerExitProgress,
                itemPlacementSpec = itemPlacementSpec,
                itemFadeSpec = itemFadeSpec,
                navController = navController,
            )
        }

        ProfileLibraryFilter.Playlists -> {
            if (library.playlists.isEmpty()) {
                profileFilterEmptyCard(
                    key = "empty_playlists",
                    titleRes = R.string.vibra_profile_empty_playlists_title,
                    bodyRes = R.string.vibra_profile_empty_playlists_body,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    actionLabelRes = R.string.vibra_menu_create,
                    onAction = onCreatePlaylist,
                )
            } else {
                profilePlaylistRows(
                    playlists = library.playlists,
                    shelf = shelf,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    navController = navController,
                    onLongPress = onLongPressItem,
                )
            }
        }

        ProfileLibraryFilter.Albums -> {
            if (library.albums.isEmpty()) {
                profileFilterEmptyCard(
                    key = "empty_albums",
                    titleRes = R.string.vibra_profile_empty_albums_title,
                    bodyRes = R.string.vibra_profile_empty_albums_body,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                )
            } else {
                profileAlbumRows(
                    albums = library.albums,
                    shelf = shelf,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    navController = navController,
                    onLongPress = onLongPressItem,
                )
            }
        }

        ProfileLibraryFilter.Artists -> {
            if (library.artists.isEmpty()) {
                profileFilterEmptyCard(
                    key = "empty_artists",
                    titleRes = R.string.vibra_profile_empty_artists_title,
                    bodyRes = R.string.vibra_profile_empty_artists_body,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                )
            } else {
                profileArtistRows(
                    artists = library.artists,
                    shelf = shelf,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    navController = navController,
                    onLongPress = onLongPressItem,
                )
            }
        }

        ProfileLibraryFilter.SavedSongs -> {
            if (library.likedSongs.isEmpty()) {
                profileFilterEmptyCard(
                    key = "empty_songs",
                    titleRes = R.string.vibra_profile_empty_songs_title,
                    bodyRes = R.string.vibra_profile_empty_songs_body,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                )
            } else {
                profileSavedSongRows(
                    songs = library.likedSongs,
                    allSongsForPlayback = library.likedSongs,
                    enabled = enabled,
                    contentDimAlpha = contentDimAlpha,
                    lowerExitProgress = lowerExitProgress,
                    itemPlacementSpec = itemPlacementSpec,
                    itemFadeSpec = itemFadeSpec,
                    actions = actions,
                )
            }
        }
    }
}

private fun LazyGridScope.profileSubSectionHeader(
    key: String,
    titleRes: Int,
    topPadding: Dp,
    actionCount: Int?,
    onAction: () -> Unit,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
) {
    item(key = key, span = { GridItemSpan(2) }, contentType = "subsection_header") {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .padding(top = topPadding, bottom = 10.dp)
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                color = VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (actionCount != null) {
                Text(
                    text = stringResource(R.string.vibra_show_all, actionCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Muted,
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onAction)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private fun LazyGridScope.profilePlaylistRows(
    playlists: List<Playlist>,
    shelf: PinnedShelfController,
    enabled: Boolean,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    navController: NavController,
    onLongPress: (ShelfTarget) -> Unit,
) {
    val count = playlists.size
    itemsIndexed(
        items = playlists,
        key = { _, p -> "prof_pl_${p.id}" },
        span = { _, _ -> GridItemSpan(2) },
        contentType = { _, _ -> "prof_pl_row" },
    ) { index, playlist ->
        val pos = GroupedItemPosition.of(index, count)
        val radii = LocalVibraRadii.current
        val subtitleText = pluralStringResource(R.plurals.n_song, playlist.songCount, playlist.songCount)
        val isPinned = shelf.isPinned(PinnedItemKind.Playlist, playlist.id)
        VibraRow(
            title = playlist.playlist.name,
            background = RowBackground.None,
            thumbnail = {
                VibraArtwork(
                    url = playlist.thumbnails.firstOrNull(),
                    shape = radii.glassThumbShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = VibraIcons.Playlist,
                    modifier = Modifier.fillMaxSize(),
                )
            },
            subtitle = { RowSubtitleText(subtitleText) },
            trailing = {
                if (isPinned) {
                    Icon(
                        painter = painterResource(VibraIcons.Pin),
                        contentDescription = stringResource(R.string.vibra_pinned),
                        tint = VibraNoir.Secondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            },
            interactionModifier =
                Modifier.combinedClickable(
                    enabled = enabled,
                    expansionShape = groupedGlassRowShape(pos, radii.glassCard),
                    onClick = { navController.navigate("local_playlist/${playlist.id}") },
                    onLongClick = {
                        onLongPress(
                            ShelfTarget(
                                kind = PinnedItemKind.Playlist,
                                id = playlist.id,
                                title = playlist.playlist.name,
                                subtitle = subtitleText,
                                artworkUrl = playlist.thumbnails.firstOrNull(),
                                localItem = playlist,
                            ),
                        )
                    },
                ),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress)
                    .vibraGroupedGlassItem(pos),
        )
    }
}

private fun LazyGridScope.profileAlbumRows(
    albums: List<Album>,
    shelf: PinnedShelfController,
    enabled: Boolean,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    navController: NavController,
    onLongPress: (ShelfTarget) -> Unit,
) {
    val count = albums.size
    itemsIndexed(
        items = albums,
        key = { _, a -> "prof_al_${a.id}" },
        span = { _, _ -> GridItemSpan(2) },
        contentType = { _, _ -> "prof_al_row" },
    ) { index, album ->
        val pos = GroupedItemPosition.of(index, count)
        val radii = LocalVibraRadii.current
        val artistsText = album.artists.joinToString { it.name }.ifBlank { stringResource(R.string.vibra_detail_album) }
        val isPinned = shelf.isPinned(PinnedItemKind.Album, album.id)
        VibraRow(
            title = album.album.title,
            background = RowBackground.None,
            thumbnail = {
                VibraArtwork(
                    url = album.album.thumbnailUrl,
                    shape = radii.glassThumbShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = VibraIcons.Album,
                    modifier = Modifier.fillMaxSize(),
                )
            },
            subtitle = { RowSubtitleText(artistsText) },
            trailing = {
                if (isPinned) {
                    Icon(
                        painter = painterResource(VibraIcons.Pin),
                        contentDescription = stringResource(R.string.vibra_pinned),
                        tint = VibraNoir.Secondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            },
            interactionModifier =
                Modifier.combinedClickable(
                    enabled = enabled,
                    expansionShape = groupedGlassRowShape(pos, radii.glassCard),
                    onClick = { navController.navigate("album/${album.id}") },
                    onLongClick = {
                        onLongPress(
                            ShelfTarget(
                                kind = PinnedItemKind.Album,
                                id = album.id,
                                title = album.album.title,
                                subtitle = artistsText,
                                artworkUrl = album.album.thumbnailUrl,
                                localItem = album,
                            ),
                        )
                    },
                ),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress)
                    .vibraGroupedGlassItem(pos),
        )
    }
}

private fun LazyGridScope.profileArtistRows(
    artists: List<Artist>,
    shelf: PinnedShelfController,
    enabled: Boolean,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    navController: NavController,
    onLongPress: (ShelfTarget) -> Unit,
) {
    val count = artists.size
    itemsIndexed(
        items = artists,
        key = { _, a -> "prof_ar_${a.id}" },
        span = { _, _ -> GridItemSpan(2) },
        contentType = { _, _ -> "prof_ar_row" },
    ) { index, artist ->
        val pos = GroupedItemPosition.of(index, count)
        val radii = LocalVibraRadii.current
        val artistSubtitle =
            if (artist.songCount > 0) {
                pluralStringResource(R.plurals.n_song, artist.songCount, artist.songCount)
            } else {
                stringResource(R.string.vibra_search_kind_artist)
            }
        val isPinned = shelf.isPinned(PinnedItemKind.Artist, artist.id)
        VibraRow(
            title = artist.artist.name,
            background = RowBackground.None,
            thumbnail = {
                VibraArtwork(
                    url = artist.artist.thumbnailUrl,
                    shape = CircleShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = VibraIcons.User,
                    modifier = Modifier.fillMaxSize(),
                )
            },
            subtitle = { RowSubtitleText(artistSubtitle) },
            trailing = {
                if (isPinned) {
                    Icon(
                        painter = painterResource(VibraIcons.Pin),
                        contentDescription = stringResource(R.string.vibra_pinned),
                        tint = VibraNoir.Secondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            },
            interactionModifier =
                Modifier.combinedClickable(
                    enabled = enabled,
                    expansionShape = groupedGlassRowShape(pos, radii.glassCard),
                    onClick = { navController.navigate("artist/${artist.id}") },
                    onLongClick = {
                        onLongPress(
                            ShelfTarget(
                                kind = PinnedItemKind.Artist,
                                id = artist.id,
                                title = artist.artist.name,
                                subtitle = artistSubtitle,
                                artworkUrl = artist.artist.thumbnailUrl,
                                localItem = artist,
                            ),
                        )
                    },
                ),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress)
                    .vibraGroupedGlassItem(pos),
        )
    }
}

private fun LazyGridScope.profileSavedSongRows(
    songs: List<Song>,
    allSongsForPlayback: List<Song>,
    enabled: Boolean,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    actions: VibraItemActions,
) {
    val count = songs.size
    itemsIndexed(
        items = songs,
        key = { _, s -> "prof_song_${s.id}" },
        span = { _, _ -> GridItemSpan(2) },
        contentType = { _, _ -> "prof_song_row" },
    ) { index, song ->
        val pos = GroupedItemPosition.of(index, count)
        val radii = LocalVibraRadii.current
        val artistText = remember(song.artists) { song.artists.joinToString { it.name } }
        val durationText =
            remember(song.song.duration) {
                song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) }
            }
        VibraRow(
            title = song.song.title,
            background = RowBackground.None,
            bounceOnTap = true,
            thumbnail = {
                VibraArtwork(
                    url = song.song.thumbnailUrl,
                    shape = radii.glassThumbShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = VibraIcons.MusicNote,
                    modifier = Modifier.fillMaxSize(),
                )
            },
            subtitle = {
                VibraTrackSubtitleRow(
                    subtitle = artistText,
                    songId = song.id,
                    isExplicit = song.song.explicit,
                )
            },
            trailing = {
                if (!durationText.isNullOrBlank()) {
                    RowDurationText(durationText)
                }
            },
            interactionModifier =
                Modifier.combinedClickable(
                    enabled = enabled,
                    expansionShape = groupedGlassRowShape(pos, radii.glassCard),
                    onClick = { actions.playSongs(allSongsForPlayback, index, null) },
                    onLongClick = { actions.showMenu(song) },
                ),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress)
                    .vibraGroupedGlassItem(pos),
        )
    }
}

private fun LazyGridScope.profileUtilityShortcutsSection(
    enabled: Boolean,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    navController: NavController,
) {
    val shortcuts =
        listOf(
            Triple("downloads", VibraIcons.Download, R.string.vibra_downloaded to "auto_playlist/downloaded"),
            Triple("history", VibraIcons.History, R.string.history to "history"),
            Triple("local", VibraIcons.Folder, R.string.vibra_device_music to "local_songs"),
        )
    item(key = "prof_util_hdr", span = { GridItemSpan(2) }, contentType = "subsection_header") {
        Text(
            text = stringResource(R.string.vibra_collections),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
            color = VibraNoir.Accent,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .padding(top = 22.dp, bottom = 10.dp)
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress),
        )
    }
    itemsIndexed(
        items = shortcuts,
        key = { _, item -> "prof_util_${item.first}" },
        span = { _, _ -> GridItemSpan(2) },
        contentType = { _, _ -> "prof_util_row" },
    ) { index, (_, iconRes, labelAndRoute) ->
        val pos = GroupedItemPosition.of(index, shortcuts.size)
        val radii = LocalVibraRadii.current
        val (labelRes, route) = labelAndRoute
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress)
                    .vibraGroupedGlassItem(pos)
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        expansionShape = groupedGlassRowShape(pos, radii.glassCard),
                        onClick = { navController.navigate(route) },
                    )
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = VibraNoir.Accent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.titleSmall,
                color = VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(VibraIcons.ChevronRight),
                contentDescription = null,
                tint = VibraNoir.Secondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun LazyGridScope.profileFilterEmptyCard(
    key: String,
    titleRes: Int,
    bodyRes: Int,
    contentDimAlpha: () -> Float,
    lowerExitProgress: () -> Float,
    itemPlacementSpec: FiniteAnimationSpec<IntOffset>,
    itemFadeSpec: FiniteAnimationSpec<Float>,
    actionLabelRes: Int? = null,
    onAction: (() -> Unit)? = null,
) {
    item(key = key, span = { GridItemSpan(2) }, contentType = "empty_card") {
        VibraMessageCard(
            title = stringResource(titleRes),
            body = stringResource(bodyRes),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = itemFadeSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeSpec,
                    )
                    .statsLowerLayer(contentDimAlpha, lowerExitProgress),
            action =
                if (actionLabelRes != null && onAction != null) {
                    {
                        VibraPrimaryWhiteButton(
                            text = stringResource(actionLabelRes),
                            height = 44.dp,
                            onClick = onAction,
                        )
                    }
                } else {
                    null
                },
        )
    }
}

/**
 * Long-press context sheet for both Pinned Shelf tiles and Section B library items.
 * Handles tile size (`Compact 1×1` / `Large 2×1`), deterministic reordering (`Move earlier` / `Move later`),
 * `Pin` / `Unpin`, and hand-off to standard media actions without modifying shared engine menus.
 */
@Composable
internal fun ProfileShelfContextModal(
    target: ShelfTarget,
    shelf: PinnedShelfController,
    actions: VibraItemActions,
    onDismiss: () -> Unit,
) {
    val modalHost = LocalVibraModalHost.current ?: return
    val currentEntry = shelf.entryFor(target.kind, target.id)
    val currentIndex = shelf.indexOf(target.kind, target.id)
    val totalPinned = shelf.entries.size

    val modalEntry =
        VibraModalEntry(
            id = "profile_shelf_context",
            alignment = Alignment.BottomCenter,
            onDismiss = onDismiss,
            content = {
                val artworkShape =
                    if (target.kind == PinnedItemKind.Artist) CircleShape else VibraDialogTokens.BadgeShape
                VibraDialogSheet {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
                    ) {
                        VibraDialogMediaHeader(
                            title = target.title,
                            subtitle = target.subtitle.ifBlank { target.kind.displayLabel() },
                            artworkUrl = target.artworkUrl,
                            artworkShape = artworkShape,
                        )

                        if (currentEntry != null) {
                            // Format selector: Compact (1x1) vs Large (2x1)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
                            ) {
                                VibraDialogQuickActionTile(
                                    label = stringResource(R.string.vibra_profile_tile_compact),
                                    icon = { TileFormatGlyph(wide = false) },
                                    selected = currentEntry.size == PinnedTileSize.Compact,
                                    onClick = {
                                        shelf.setSize(target.kind, target.id, PinnedTileSize.Compact)
                                        onDismiss()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                VibraDialogQuickActionTile(
                                    label = stringResource(R.string.vibra_profile_tile_wide),
                                    icon = { TileFormatGlyph(wide = true) },
                                    selected = currentEntry.size == PinnedTileSize.Wide,
                                    onClick = {
                                        shelf.setSize(target.kind, target.id, PinnedTileSize.Wide)
                                        onDismiss()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            // Reorder, Unpin, and standard More Options
                            VibraDialogSection(contentPadding = PaddingValues(vertical = 4.dp)) {
                                VibraDialogOptionRow(
                                    title = stringResource(R.string.vibra_profile_move_earlier),
                                    iconRes = VibraIcons.Back,
                                    enabled = currentIndex > 0,
                                    onClick = { shelf.moveEarlier(target.kind, target.id) },
                                )
                                VibraDialogDivider(startIndent = 44.dp)
                                VibraDialogOptionRow(
                                    title = stringResource(R.string.vibra_profile_move_later),
                                    iconRes = VibraIcons.ChevronRight,
                                    enabled = currentIndex in 0 until (totalPinned - 1),
                                    onClick = { shelf.moveLater(target.kind, target.id) },
                                )
                                VibraDialogDivider(startIndent = 44.dp)
                                VibraDialogOptionRow(
                                    title = stringResource(R.string.vibra_profile_unpin_from_shelf),
                                    iconRes = VibraIcons.CloseCircle,
                                    destructive = true,
                                    onClick = {
                                        shelf.unpin(target.kind, target.id)
                                        onDismiss()
                                    },
                                )
                                if (target.localItem != null) {
                                    VibraDialogDivider(startIndent = 44.dp)
                                    VibraDialogOptionRow(
                                        title = stringResource(R.string.vibra_more_actions),
                                        iconRes = VibraIcons.MenuDots,
                                        onClick = {
                                            onDismiss()
                                            actions.showMenu(target.localItem)
                                        },
                                    )
                                }
                            }
                        } else {
                            // Quick actions for unpinned library items
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
                            ) {
                                VibraDialogQuickActionTile(
                                    label = stringResource(R.string.vibra_profile_pin_to_shelf),
                                    iconRes = VibraIcons.Pin,
                                    onClick = {
                                        shelf.pin(target.kind, target.id, PinnedTileSize.Compact)
                                        onDismiss()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                if (target.localItem != null) {
                                    VibraDialogQuickActionTile(
                                        label = stringResource(R.string.play),
                                        iconRes = VibraIcons.Play,
                                        onClick = {
                                            onDismiss()
                                            actions.play(target.localItem)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            VibraDialogSection(contentPadding = PaddingValues(vertical = 4.dp)) {
                                VibraDialogOptionRow(
                                    title = "${stringResource(R.string.vibra_profile_pin_to_shelf)} · ${stringResource(R.string.vibra_profile_tile_wide)}",
                                    leading = { TileFormatGlyph(wide = true) },
                                    onClick = {
                                        shelf.pin(target.kind, target.id, PinnedTileSize.Wide)
                                        onDismiss()
                                    },
                                )
                                if (target.localItem != null) {
                                    VibraDialogDivider(startIndent = 44.dp)
                                    VibraDialogOptionRow(
                                        title = stringResource(R.string.vibra_more_actions),
                                        iconRes = VibraIcons.MenuDots,
                                        onClick = {
                                            onDismiss()
                                            actions.showMenu(target.localItem)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            },
        )

    SideEffect { modalHost.show(modalEntry) }
    DisposableEffect(modalHost) {
        onDispose { modalHost.dismiss("profile_shelf_context") }
    }
}

@Composable
private fun TileFormatGlyph(wide: Boolean) {
    val color = LocalContentColor.current
    if (wide) {
        Box(
            modifier =
                Modifier
                    .size(width = 22.dp, height = 13.dp)
                    .border(1.75.dp, color, RoundedCornerShape(4.dp)),
        )
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(10.dp)
                        .border(1.75.dp, color, RoundedCornerShape(3.dp)),
            )
            Box(
                modifier =
                    Modifier
                        .size(10.dp)
                        .border(1.75.dp, color.copy(alpha = 0.45f), RoundedCornerShape(3.dp)),
            )
        }
    }
}

private fun groupedGlassRowShape(
    position: GroupedItemPosition,
    radius: Dp,
): Shape = app.vibra.ui.components.vibraGroupedItemShape(position, radius)

@get:DrawableRes
private val PinnedItemKind.badgeIconRes: Int
    get() =
        when (this) {
            PinnedItemKind.Playlist -> VibraIcons.List
            PinnedItemKind.Album -> VibraIcons.Album
            PinnedItemKind.Artist -> VibraIcons.User
            PinnedItemKind.Liked -> VibraIcons.HeartFilled
        }

@get:DrawableRes
private val PinnedItemKind.fallbackIconRes: Int
    get() =
        when (this) {
            PinnedItemKind.Playlist -> VibraIcons.Playlist
            PinnedItemKind.Album -> VibraIcons.Album
            PinnedItemKind.Artist -> VibraIcons.User
            PinnedItemKind.Liked -> VibraIcons.HeartFilled
        }

@Composable
private fun PinnedItemKind.displayLabel(): String =
    when (this) {
        PinnedItemKind.Playlist -> stringResource(R.string.vibra_detail_playlist)
        PinnedItemKind.Album -> stringResource(R.string.vibra_detail_album)
        PinnedItemKind.Artist -> stringResource(R.string.vibra_search_kind_artist)
        PinnedItemKind.Liked -> stringResource(R.string.liked)
    }

private const val AllModeSectionPreviewLimit = 6
private const val AllModeSongsPreviewLimit = 8

private val PinnedCompactScrim =
    Brush.verticalGradient(
        0.0f to Color.Transparent,
        0.38f to Color.Transparent,
        0.72f to Color(0xB3000000),
        1.0f to Color(0xF0000000),
    )

private val PinnedWideScrim =
    Brush.horizontalGradient(
        0.0f to Color(0xE0141418),
        0.55f to Color(0xCC141418),
        1.0f to Color(0x99141418),
    )
