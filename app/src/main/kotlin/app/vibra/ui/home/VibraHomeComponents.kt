/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

@Immutable
data class HomeMediaCard(
    val id: String,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    @DrawableRes val fallbackIcon: Int = R.drawable.album,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

@Immutable
data class HomeSongEntry(
    val id: String,
    val title: String,
    val artist: String,
    val duration: String?,
    val artworkUrl: String?,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

@Immutable
data class HomeMixEntry(
    val id: String,
    val label: String,
    val color: Color,
    val shapeKind: MixShapeKind,
    val onClick: () -> Unit,
)

enum class MixShapeKind { Cookie, Sunny, Burst }

/**
 * 1:1 Figma "Large Grid" (Node 59499:7328):
 * Frosted glass container (radius 22 dp, padding 11 dp, gap 8 dp) containing:
 * - Left: 1 square VibraAlbumCover (compact = false, radius 11 dp, overlaid title 22 sp + artist 12 sp)
 * - Right: 2x2 square VibraAlbumCover tiles (compact = true, radius 11 dp)
 */
@Composable
fun HomeLargeGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val hero = items.first()
    val secondary = items.drop(1).take(4)
    val cardShape = remember { RoundedCornerShape(VibraDimens.GlassRadius) }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(shape = cardShape, blurRadius = 16.dp)
                .padding(11.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VibraAlbumCover(
            title = hero.title,
            subtitle = hero.subtitle,
            artworkUrl = hero.artworkUrl,
            onClick = hero.onClick,
            onLongClick = hero.onLongClick,
            compact = false,
            cornerRadius = 11.dp,
            titleSize = 22.sp,
            titleWeight = FontWeight.Medium,
            fallbackIcon = hero.fallbackIcon,
            modifier = Modifier.weight(1f),
        )

        if (secondary.isNotEmpty()) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GridSlot(secondary.getOrNull(0), Modifier.weight(1f))
                    GridSlot(secondary.getOrNull(1), Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GridSlot(secondary.getOrNull(2), Modifier.weight(1f))
                    GridSlot(secondary.getOrNull(3), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun GridSlot(
    item: HomeMediaCard?,
    modifier: Modifier = Modifier,
) {
    if (item != null) {
        VibraAlbumCover(
            title = item.title,
            subtitle = item.subtitle,
            artworkUrl = item.artworkUrl,
            onClick = item.onClick,
            onLongClick = item.onLongClick,
            compact = true,
            cornerRadius = 11.dp,
            fallbackIcon = item.fallbackIcon,
            modifier = modifier,
        )
    } else {
        Spacer(modifier = modifier.aspectRatio(1f))
    }
}

/**
 * 1:1 Figma "+songs" (Node 58783:1250):
 * Unified frosted glass card (radius 22 dp, padding 7 dp) holding rows of 63 dp height:
 * - 42 dp cover (radius 12 dp)
 * - 16 sp SemiBold white title + 12 sp Medium 50% white artist
 * - 12 sp Medium white duration at trailing end (long-press opens song menu)
 */
@Composable
fun HomeSongsCard(
    songs: List<HomeSongEntry>,
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return
    val cardShape = remember { RoundedCornerShape(VibraDimens.GlassRadius) }
    val thumbShape = remember { RoundedCornerShape(12.dp) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(shape = cardShape, blurRadius = 16.dp)
                .padding(7.dp),
    ) {
        songs.forEach { song ->
            val haptics = rememberVibraHaptics()
            val interactionSource = remember { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val rowShape = remember { RoundedCornerShape(15.dp) }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(VibraDimens.RowHeight)
                        .clip(rowShape)
                        .background(if (pressed) VibraNoir.TappedSurface else Color.Transparent)
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                song.onClick()
                            },
                            onLongClick =
                                song.onLongClick?.let { long ->
                                    {
                                        haptics.longPress()
                                        long()
                                    }
                                },
                        ).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VibraArtwork(
                    url = song.artworkUrl,
                    shape = thumbShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = R.drawable.music_note,
                    modifier =
                        Modifier
                            .size(42.dp)
                            .border(0.75.dp, VibraNoir.SurfaceStroke, thumbShape),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (song.artist.isNotBlank()) {
                        Text(
                            text = song.artist,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                            color = VibraNoir.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!song.duration.isNullOrBlank()) {
                    Text(
                        text = song.duration,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 1:1 Figma "Quick Grid" (Node 59439:16419):
 * Square 3x3 frosted glass card (radius 22 dp, padding 10 dp, gap 10 dp) of 9 quick-pick covers.
 */
@Composable
fun HomeQuickGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    if (items.size < 3) return
    val visible = items.take(9)
    val rows = visible.chunked(3)
    val cardShape = remember { RoundedCornerShape(VibraDimens.GlassRadius) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(shape = cardShape, blurRadius = 16.dp)
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (col in 0 until 3) {
                    val item = rowItems.getOrNull(col)
                    if (item != null) {
                        VibraAlbumCover(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.artworkUrl,
                            onClick = item.onClick,
                            onLongClick = item.onLongClick,
                            compact = true,
                            cornerRadius = 12.dp,
                            fallbackIcon = item.fallbackIcon,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f).aspectRatio(1f))
                    }
                }
            }
        }
    }
}

/**
 * 1:1 Figma "Mix Grid" (Node 59518:8157):
 * Bento 1 + 2x2 frosted glass card (radius 22 dp, padding 11 dp, gap 8 dp) for Your Mix + personalized mixes.
 */
@Composable
fun HomeMixGridCard(
    primary: HomeMixEntry,
    secondary: List<HomeMixEntry>,
    modifier: Modifier = Modifier,
) {
    val cardShape = remember { RoundedCornerShape(VibraDimens.GlassRadius) }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(shape = cardShape, blurRadius = 16.dp)
                .padding(11.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MixTile(
            entry = primary,
            large = true,
            modifier = Modifier.weight(1f),
        )
        if (secondary.isNotEmpty()) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    secondary.getOrNull(0)?.let { MixTile(it, large = false, Modifier.weight(1f)) }
                        ?: Spacer(Modifier.weight(1f).aspectRatio(1f))
                    secondary.getOrNull(1)?.let { MixTile(it, large = false, Modifier.weight(1f)) }
                        ?: Spacer(Modifier.weight(1f).aspectRatio(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    secondary.getOrNull(2)?.let { MixTile(it, large = false, Modifier.weight(1f)) }
                        ?: Spacer(Modifier.weight(1f).aspectRatio(1f))
                    secondary.getOrNull(3)?.let { MixTile(it, large = false, Modifier.weight(1f)) }
                        ?: Spacer(Modifier.weight(1f).aspectRatio(1f))
                }
            }
        }
    }
}

@Composable
private fun MixTile(
    entry: HomeMixEntry,
    large: Boolean,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = VibraMotion.press(),
        label = "mixTileScale",
    )
    val tileShape = remember { RoundedCornerShape(12.dp) }
    val motifShape: Shape =
        when (entry.shapeKind) {
            MixShapeKind.Cookie -> MaterialShapes.Cookie9Sided.toShape()
            MixShapeKind.Sunny -> MaterialShapes.Sunny.toShape()
            MixShapeKind.Burst -> MaterialShapes.SoftBurst.toShape()
        }

    Box(
        modifier =
            modifier
                .aspectRatio(1f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(tileShape)
                .background(entry.color)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                ) {
                    haptics.press()
                    entry.onClick()
                },
        contentAlignment = Alignment.Center,
    ) {
        // 40% dark glaze matching Figma Mix Grid tiles
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.36f)))

        // Decorative clipped geometric shapes matching Figma Mix Grid motifs
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = if (large) 26.dp else 14.dp, y = if (large) (-26).dp else (-14).dp)
                    .size(if (large) 120.dp else 58.dp)
                    .clip(motifShape)
                    .background(Color.White.copy(alpha = 0.16f)),
        )
        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = if (large) (-28).dp else (-14).dp, y = if (large) 28.dp else 14.dp)
                    .size(if (large) 110.dp else 52.dp)
                    .clip(motifShape)
                    .background(Color.White.copy(alpha = 0.12f)),
        )

        Text(
            text = entry.label,
            style =
                if (large) {
                    MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold)
                } else {
                    MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                },
            color = VibraNoir.Accent,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = if (large) 12.dp else 6.dp),
        )

        Box(modifier = Modifier.fillMaxSize().border(1.dp, VibraNoir.SurfaceStroke, tileShape))
    }
}

/**
 * Uniform section header + horizontal carousel of 140 dp [VibraAlbumCover] cards (radius 22 dp).
 */
@Composable
fun HomeAlbumCarouselSection(
    title: String,
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null,
) {
    if (items.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HomeSectionHeaderRow(title = title, onSeeAll = onSeeAll)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(items, key = { it.id }) { card ->
                VibraAlbumCover(
                    title = card.title,
                    subtitle = card.subtitle,
                    artworkUrl = card.artworkUrl,
                    onClick = card.onClick,
                    onLongClick = card.onLongClick,
                    compact = false,
                    cornerRadius = VibraDimens.GlassRadius,
                    titleSize = 16.sp,
                    fallbackIcon = card.fallbackIcon,
                    modifier = Modifier.size(144.dp),
                )
            }
        }
    }
}

@Composable
fun HomeSectionHeaderRow(
    title: String,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = VibraDimens.Gutter),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
            color = VibraNoir.Accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onSeeAll != null) {
            Text(
                text = stringResource(R.string.vibra_see_all),
                style = MaterialTheme.typography.titleSmall,
                color = VibraNoir.Muted,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onSeeAll)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
