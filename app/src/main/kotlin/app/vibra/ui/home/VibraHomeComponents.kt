/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import kotlin.math.abs
import moe.rukamori.archivetune.R

@Immutable
data class HomeMediaCard(
    val id: String,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val kind: MediaCardKind = MediaCardKind.Album,
    @DrawableRes val fallbackIcon: Int = kind.defaultFallbackIcon,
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
    val onLongClick: (() -> Unit)? = null,
)

enum class MixShapeKind {
    Cookie,
    Sunny,
    Burst,
    Clover,
    Flower,
    Gem,
    Puffy,
}

/** Curated vibrant palette for procedural Mix covers (distinct color per tile). */
val MixVibrantPalette: List<Color> =
    listOf(
        Color(0xFFFF4D63), // Coral Red
        Color(0xFF1DD960), // Emerald
        Color(0xFF8A38F5), // Violet
        Color(0xFF2F80ED), // Electric Blue
        Color(0xFFFF7A2F), // Sunset Orange
        Color(0xFFE91E8C), // Magenta
        Color(0xFF00BFA5), // Teal
        Color(0xFFF5A623), // Amber Gold
        Color(0xFF6C5CE7), // Indigo
        Color(0xFF00B8D4), // Cyan
    )

/**
 * 1:1 Figma "Large Grid" (Node 59499:7328):
 * Frosted glass container (radius 22 dp, padding 11 dp, gap 8 dp) containing:
 * - Left: 1 square VibraAlbumCover (compact = false, radius 11 dp, overlaid icon+title+artist)
 * - Right: 2x2 square/circular VibraAlbumCover tiles (compact = true, radius 11 dp)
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
                .vibraGlassSurface(shape = cardShape, blurRadius = 18.dp)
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
            kind = hero.kind,
            compact = false,
            cornerRadius = 11.dp,
            titleSize = 21.sp,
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
            kind = item.kind,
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
 * Unified frosted glass card (radius 22 dp, padding 7 dp) holding rows of 63 dp height.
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
                .vibraGlassSurface(shape = cardShape, blurRadius = 18.dp)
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
 * 1:1 Figma "Quick Grid" (Node 59439:16419) — Speed Dial mixing songs, albums, playlists & artists.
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
                .vibraGlassSurface(shape = cardShape, blurRadius = 18.dp)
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
                            kind = item.kind,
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
 * Procedural Mix Grid (1 + 2x2):
 * - Distinct vibrant background color per mix tile
 * - Pair of MD3 geometric shapes on left & right sides drawn with thin STROKE ONLY at 40% white opacity
 * - Centered crisp title; tap opens the playlist (long-press plays immediately)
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
                .vibraGlassSurface(shape = cardShape, blurRadius = 18.dp)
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
            MixShapeKind.Clover -> MaterialShapes.Clover4Leaf.toShape()
            MixShapeKind.Flower -> MaterialShapes.Flower.toShape()
            MixShapeKind.Gem -> MaterialShapes.Gem.toShape()
            MixShapeKind.Puffy -> MaterialShapes.Puffy.toShape()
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
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        entry.onClick()
                    },
                    onLongClick =
                        entry.onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ),
        contentAlignment = Alignment.Center,
    ) {
        // Subtle atmospheric depth glaze so white outlines & centered text pop vibrantly
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.14f), Color.Black.copy(alpha = 0.44f)),
                        ),
                    ),
        )

        // Pair of MD3 shapes on left & right sides: STROKE ONLY (thin crisp outline) at 40% opacity
        Canvas(modifier = Modifier.fillMaxSize()) {
            val shapeDiam = size.minDimension * if (large) 0.78f else 0.84f
            val strokePx = (if (large) 2.2.dp else 1.6.dp).toPx()
            val outline = motifShape.createOutline(Size(shapeDiam, shapeDiam), layoutDirection, this)
            val strokeColor = Color.White.copy(alpha = 0.40f)
            val strokeStyle = Stroke(width = strokePx)

            // Left-side paired shape
            withTransform({
                translate(left = -shapeDiam * 0.44f, top = (size.height - shapeDiam) * 0.5f - size.height * 0.12f)
                rotate(degrees = -14f, pivot = Offset(shapeDiam * 0.5f, shapeDiam * 0.5f))
            }) {
                drawOutline(outline = outline, color = strokeColor, style = strokeStyle)
            }

            // Right-side paired shape
            withTransform({
                translate(left = size.width - shapeDiam * 0.56f, top = (size.height - shapeDiam) * 0.5f + size.height * 0.12f)
                rotate(degrees = 18f, pivot = Offset(shapeDiam * 0.5f, shapeDiam * 0.5f))
            }) {
                drawOutline(outline = outline, color = strokeColor, style = strokeStyle)
            }
        }

        Text(
            text = entry.label,
            style =
                if (large) {
                    MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp, fontWeight = FontWeight.Bold)
                } else {
                    MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 17.sp)
                },
            color = VibraNoir.Accent,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = if (large) 14.dp else 8.dp),
        )

        Box(modifier = Modifier.fillMaxSize().border(1.dp, VibraNoir.SurfaceStroke, tileShape))
    }
}

/**
 * Compact 2×2 glass block for 2–4 media items (replaces flat horizontal carousels in Vibra Home).
 * Every cover carries its media-type icon before the title; artists render circular.
 */
@Composable
fun HomeQuadGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    val cells = items.take(4)
    if (cells.isEmpty()) return
    val outerShape = RoundedCornerShape(VibraDimens.GlassRadius)
    val rows = cells.chunked(2)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(shape = outerShape, blurRadius = 18.dp)
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowItems.forEach { card ->
                    VibraAlbumCover(
                        title = card.title,
                        subtitle = card.subtitle,
                        artworkUrl = card.artworkUrl,
                        onClick = card.onClick,
                        onLongClick = card.onLongClick,
                        kind = card.kind,
                        compact = false,
                        cornerRadius = 13.dp,
                        titleSize = 15.sp,
                        fallbackIcon = card.fallbackIcon,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size < 2) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Multi-block horizontal deck (Augusto's weighted horizontal block row):
 * Lets multiple matched-height Vibra glass blocks live on the same row and be swiped horizontally
 * with deliberate, weighted snap resistance (`snapPositionalThreshold = 0.42f` + `0.76x` drag weight)
 * so vertical scrolling never triggers accidental swipes while intentional swipes feel solid & tactile.
 */
@Composable
fun HomeBlockPagerDeck(
    pageCount: Int,
    pageTitle: (Int) -> String?,
    pageSeeAll: (Int) -> (() -> Unit)?,
    modifier: Modifier = Modifier,
    pageContent: @Composable (page: Int) -> Unit,
) {
    if (pageCount <= 0) return
    val pagerState = rememberPagerState(pageCount = { pageCount })

    // Heavy deliberate horizontal feel: consumes ~24% of raw horizontal drag to add tactile weight
    val heavyHorizontalDrag =
        remember {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source == NestedScrollSource.UserInput && abs(available.x) > abs(available.y)) {
                        return Offset(available.x * 0.24f, 0f)
                    }
                    return Offset.Zero
                }
            }
        }

    val weightedFling =
        PagerDefaults.flingBehavior(
            state = pagerState,
            pagerSnapDistance = PagerSnapDistance.atMost(1),
            snapPositionalThreshold = 0.42f,
            snapAnimationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
        )

    val currentTitle = pageTitle(pagerState.currentPage)
    val anyTitle = remember(pageCount, currentTitle) { (0 until pageCount).any { !pageTitle(it).isNullOrBlank() } }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (anyTitle) {
            AnimatedContent(
                targetState = pagerState.currentPage,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "blockDeckHeader",
            ) { page ->
                val title = pageTitle(page)
                if (!title.isNullOrBlank()) {
                    HomeSectionHeaderRow(
                        title = title,
                        onSeeAll = pageSeeAll(page),
                    )
                } else {
                    Spacer(Modifier.height(24.dp))
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
            pageSpacing = 10.dp,
            flingBehavior = weightedFling,
            beyondViewportPageCount = 1,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .nestedScroll(heavyHorizontalDrag),
        ) { page ->
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val pageOffset = abs((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f)
                            val s = 1f - 0.045f * pageOffset
                            scaleX = s
                            scaleY = s
                            alpha = 1f - 0.28f * pageOffset
                        },
            ) {
                pageContent(page)
            }
        }

        if (pageCount > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pageCount) { idx ->
                    val selected = pagerState.currentPage == idx
                    val dotWidth by animateDpAsState(
                        targetValue = if (selected) 18.dp else 5.dp,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium),
                        label = "deckDotWidth",
                    )
                    Box(
                        modifier =
                            Modifier
                                .height(5.dp)
                                .width(dotWidth)
                                .clip(CircleShape)
                                .background(
                                    if (selected) VibraNoir.Accent.copy(alpha = 0.82f) else VibraNoir.Accent.copy(alpha = 0.22f),
                                ),
                    )
                }
            }
        }
    }
}

/**
 * Uniform section header + horizontal carousel of 144 dp [VibraAlbumCover] cards (radius 22 dp).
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
                    kind = card.kind,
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
