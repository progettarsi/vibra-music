/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R

@Immutable
data class HomeSpotlightEntry(
    val id: String,
    val eyebrow: String,
    val metaTag: String?,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val kind: MediaCardKind = MediaCardKind.Album,
    val onOpen: () -> Unit,
    val onPlay: () -> Unit,
    val onRadio: (() -> Unit)? = null,
    val onLongClick: (() -> Unit)? = null,
)

@Immutable
data class HomeSimilarAnchor(
    val seedId: String,
    val eyebrow: String,
    val seedTitle: String,
    val seedArtworkUrl: String?,
    val seedCircular: Boolean,
    val onOpenSeed: () -> Unit,
    val onSeedRadio: (() -> Unit)? = null,
    val items: List<HomeMediaCard>,
    val relatedArtists: List<HomeArtistEntry> = emptyList(),
    val relatedMedia: List<HomeMediaCard> = emptyList(),
)

@Immutable
data class HomeArtistEntry(
    val id: String,
    val name: String,
    val artworkUrl: String?,
    val onOpen: () -> Unit,
    val onRadio: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

@Immutable
data class HomeDuoItem(
    val card: HomeMediaCard,
    val onPlay: (() -> Unit)? = null,
)

@Composable
private fun CompactMediaPill(
    card: HomeMediaCard,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = VibraMotion.press(),
        label = "compactMediaPillScale",
    )
    val pillShape = radii.glassRowShape
    val isArtist = card.kind == MediaCardKind.Artist
    val thumbShape = if (isArtist) CircleShape else radii.glassThumbShape
    val isLiked = isLikedSongsArtworkUrl(card.artworkUrl)
    val fallbackSubtitle =
        when (card.kind) {
            MediaCardKind.Song -> stringResource(R.string.songs)
            MediaCardKind.Album -> stringResource(R.string.vibra_detail_album)
            MediaCardKind.Playlist -> stringResource(R.string.vibra_detail_playlist)
            MediaCardKind.Artist -> stringResource(R.string.artists)
            MediaCardKind.Podcast -> stringResource(R.string.vibra_search_kind_podcast)
        }
    val subText = card.subtitle?.takeIf { it.isNotBlank() } ?: fallbackSubtitle
    val fill = if (pressed) colors.contentGlassTapped else Color.Unspecified

    Row(
        modifier =
            modifier
                .heightIn(min = 56.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.vibraGlassSurface(
                    shape = pillShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = fill,
                    role = VibraGlassRole.Content,
                ).combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = pillShape,
                    bounce = false,
                    onClick = {
                        haptics.press()
                        card.onClick()
                    },
                    onLongClick =
                        card.onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ).padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        VibraArtwork(
            url = card.artworkUrl,
            shape = thumbShape,
            sizePx = SmallArtworkPx,
            fallbackIcon = card.fallbackIcon,
            modifier =
                Modifier
                    .size(44.dp)
                    .border(0.75.dp, colors.surfaceStroke, thumbShape),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = card.title,
                style =
                    MaterialTheme.typography.titleSmall.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 16.sp,
                    ),
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.expansionElement(card.title, "title"),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    painter = painterResource(if (isLiked) VibraIcons.HeartFilled else card.kind.badgeIconRes),
                    contentDescription = null,
                    tint = colors.secondary,
                    modifier = Modifier.size(10.dp),
                )
                Text(
                    text = subText,
                    style =
                        MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                        ),
                    color = colors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 2. Featured Spotlight / New Release:
 * VIBRA widescreen cover card with adaptive [LocalVibraRadii], Level-1 content shadow,
 * top-layer `1 dp` [VibraTheme.colors.surfaceStroke], and a frosted [VibraGlassIconButton] Play CTA.
 */
@Composable
fun HomeSpotlightCard(
    entry: HomeSpotlightEntry,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = VibraMotion.press(),
        label = "spotlightScale",
    )
    val cardShape = LocalVibraRadii.current.glassCardShape
    val playCd = stringResource(R.string.play)
    val kickerText =
        remember(entry.eyebrow, entry.metaTag) {
            listOfNotNull(
                entry.eyebrow.takeIf { it.isNotBlank() },
                entry.metaTag?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").uppercase()
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(200.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.vibraCardDropShadow(shape = cardShape, radius = 14.dp, offsetY = 5.dp, alpha = 0.42f)
                .clip(cardShape)
                .background(colors.surfaceFallback)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = cardShape,
                    bounce = false,
                    onClick = {
                        haptics.press()
                        entry.onOpen()
                    },
                    onLongClick =
                        entry.onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ),
    ) {
        VibraArtwork(
            url = entry.artworkUrl,
            shape = RectangleShape,
            contentDescription = entry.title,
            sizePx = 640,
            fallbackIcon = entry.kind.defaultFallbackIcon,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(SpotlightScrim),
        )

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            if (kickerText.isNotBlank()) {
                Box(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f), CircleShape)
                            .border(0.75.dp, colors.surfaceStroke, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = kickerText,
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.9.sp,
                                lineHeight = 13.sp,
                            ),
                        color = colors.accent.copy(alpha = 0.94f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Spacer(Modifier.height(1.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = entry.title,
                        style =
                            MaterialTheme.typography.titleLarge.copy(
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 25.sp,
                            ),
                        color = colors.accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.expansionElement(entry.title, "title"),
                    )
                    entry.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                        Text(
                            text = sub,
                            style =
                                MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 16.sp,
                                ),
                            color = colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                VibraGlassIconButton(
                    icon = VibraIcons.Play,
                    contentDescription = playCd,
                    onClick = entry.onPlay,
                    size = 44.dp,
                    iconSize = 17.dp,
                    tint = colors.accent,
                    role = VibraGlassRole.Content,
                )
            }
        }

        // Crisp 1 dp 10% white perimeter stroke on top of artwork + scrim.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .border(1.dp, colors.surfaceStroke, cardShape),
        )
    }
}

/**
 * 3. Editorial Artist Showcase (Figma "Artist's Card" 59651:8653):
 * Full-width edge-to-edge heavy ultra-wide italic artist name behind an overlapping
 * Big 3 photo collage strictly of that artist's own releases (1 taller wide hero +
 * 2 large squares with VIBRA `1 dp` `surfaceStroke` borders & Level-1 shadows), optionally
 * followed by a 100% vertical "Because you listen to {Artist}" frosted glass section.
 */
@Composable
fun HomeSimilarAnchorCard(
    anchor: HomeSimilarAnchor,
    modifier: Modifier = Modifier,
) {
    val picks = anchor.items.take(3)
    if (picks.size < 2) return
    val cardRadius = LocalVibraRadii.current.glassCard
    val becauseLabel =
        remember(anchor.eyebrow, anchor.seedTitle) {
            if (anchor.eyebrow.contains(anchor.seedTitle, ignoreCase = true)) {
                anchor.eyebrow
            } else {
                "${anchor.eyebrow} ${anchor.seedTitle}"
            }
        }

    HomeEditorialSection(
        title = anchor.seedTitle,
        onTitleClick = anchor.onOpenSeed,
        overlapFraction = 0.40f,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (picks.size >= 3) {
                val hero = picks[0]
                HomeEditorialCoverTile(
                    title = hero.title,
                    artworkUrl = hero.artworkUrl,
                    onClick = hero.onClick,
                    onLongClick = hero.onLongClick,
                    kind = hero.kind,
                    cornerRadius = cardRadius,
                    titleSize = 24.sp,
                    titleWeight = FontWeight.ExtraBold,
                    centeredTitle = true,
                    uppercaseTitle = true,
                    fallbackIcon = hero.fallbackIcon,
                    aspectRatio = null,
                    modifier = Modifier.fillMaxWidth().height(204.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    picks.drop(1).take(2).forEach { card ->
                        HomeEditorialCoverTile(
                            title = card.title,
                            artworkUrl = card.artworkUrl,
                            onClick = card.onClick,
                            onLongClick = card.onLongClick,
                            kind = card.kind,
                            cornerRadius = cardRadius,
                            titleSize = 17.sp,
                            titleWeight = FontWeight.SemiBold,
                            fallbackIcon = card.fallbackIcon,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    picks.forEach { card ->
                        HomeEditorialCoverTile(
                            title = card.title,
                            subtitle = card.subtitle,
                            artworkUrl = card.artworkUrl,
                            onClick = card.onClick,
                            onLongClick = card.onLongClick,
                            kind = card.kind,
                            cornerRadius = cardRadius,
                            titleSize = 17.sp,
                            titleWeight = FontWeight.SemiBold,
                            fallbackIcon = card.fallbackIcon,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (anchor.relatedArtists.isNotEmpty() || anchor.relatedMedia.isNotEmpty()) {
                HomeVerticalBecauseSection(
                    label = becauseLabel,
                    relatedArtists = anchor.relatedArtists,
                    relatedMedia = anchor.relatedMedia,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/**
 * 4. Artist Strip:
 * Circular portraits matching VIBRA's artist cover tokens (`1 dp` `surfaceStroke` + Level-1 shadow).
 */
@Composable
fun HomeArtistOrbitCard(
    artists: List<HomeArtistEntry>,
    modifier: Modifier = Modifier,
) {
    val visible = artists.take(4)
    if (visible.size < 3) return

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        visible.forEach { artist ->
            ArtistOrbitItem(
                artist = artist,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ArtistOrbitItem(
    artist: HomeArtistEntry,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = VibraMotion.press(),
        label = "artistOrbitScale",
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }.vibraCardDropShadow(shape = CircleShape, radius = 12.dp, offsetY = 4.dp, alpha = 0.35f)
                    .clip(CircleShape)
                    .background(colors.surfaceFallback)
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        expansionShape = CircleShape,
                        bounce = false,
                        onClick = {
                            haptics.press()
                            artist.onOpen()
                        },
                        onLongClick = {
                            haptics.longPress()
                            (artist.onLongClick ?: artist.onRadio)()
                        },
                    ),
        ) {
            VibraArtwork(
                url = artist.artworkUrl,
                shape = CircleShape,
                contentDescription = artist.name,
                sizePx = SmallArtworkPx,
                fallbackIcon = VibraIcons.User,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .border(1.dp, colors.surfaceStroke, CircleShape),
            )
        }

        Text(
            text = artist.name,
            style =
                MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 15.sp,
                ),
            color = colors.accent.copy(alpha = 0.90f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.expansionElement(artist.name, "title"),
        )
    }
}

/**
 * 5. Duo / Trio Cover Split (2–3 items):
 * Uses adaptive [LocalVibraRadii] and `1 dp` [VibraTheme.colors.surfaceStroke] borders.
 */
@Composable
fun HomeDuoSplitCard(
    items: List<HomeDuoItem>,
    modifier: Modifier = Modifier,
) {
    if (items.size < 2) return
    val cardRadius = LocalVibraRadii.current.glassCard

    if (items.size == 2) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items.forEach { item ->
                val card = item.card
                HomeEditorialCoverTile(
                    title = card.title,
                    subtitle = card.subtitle,
                    artworkUrl = card.artworkUrl,
                    onClick = card.onClick,
                    onLongClick = card.onLongClick,
                    kind = card.kind,
                    cornerRadius = cardRadius,
                    titleSize = 16.5.sp,
                    titleWeight = FontWeight.SemiBold,
                    fallbackIcon = card.fallbackIcon,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        val lead = items[0].card
        val pair = items.drop(1).take(2)
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HomeEditorialCoverTile(
                title = lead.title,
                subtitle = lead.subtitle,
                artworkUrl = lead.artworkUrl,
                onClick = lead.onClick,
                onLongClick = lead.onLongClick,
                kind = lead.kind,
                cornerRadius = cardRadius,
                titleSize = 21.sp,
                titleWeight = FontWeight.Bold,
                centeredTitle = true,
                fallbackIcon = lead.fallbackIcon,
                aspectRatio = null,
                modifier = Modifier.fillMaxWidth().height(158.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { entry ->
                    val card = entry.card
                    HomeEditorialCoverTile(
                        title = card.title,
                        artworkUrl = card.artworkUrl,
                        onClick = card.onClick,
                        onLongClick = card.onLongClick,
                        kind = card.kind,
                        cornerRadius = cardRadius,
                        titleSize = 16.sp,
                        titleWeight = FontWeight.SemiBold,
                        fallbackIcon = card.fallbackIcon,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private val SpotlightScrim =
    Brush.verticalGradient(
        0.0f to Color.Black.copy(alpha = 0.44f),
        0.28f to Color.Black.copy(alpha = 0.14f),
        0.55f to Color.Black.copy(alpha = 0.20f),
        1.0f to Color.Black.copy(alpha = 0.88f),
    )

/**
 * 6. Featured Songs Stack (Horizontal VIBRA Glass Fade Cards):
 * Highlighted lead track (94 dp tall with frosted VIBRA glass Play button) stacked above
 * 2–3 sleek 72 dp horizontal glass fade song cards.
 */
@Composable
fun HomeSongsFeaturedCard(
    songs: List<HomeSongEntry>,
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return
    val lead = songs.first()
    val supporting = songs.drop(1).take(3)
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val playCd = stringResource(R.string.play)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        HomeHorizontalFadeCard(
            title = lead.title,
            subtitle = lead.artist,
            artworkUrl = lead.artworkUrl,
            onClick = lead.onClick,
            onLongClick = lead.onLongClick,
            height = 94.dp,
            cornerRadius = radii.glassCard,
            titleSize = 17.sp,
            titleWeight = FontWeight.Bold,
            fallbackIcon = VibraIcons.MusicNote,
            trailing = {
                Box(
                    modifier =
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(colors.badgeFill, CircleShape)
                            .border(1.dp, colors.surfaceStroke, CircleShape)
                            .semantics { contentDescription = playCd },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(14.dp),
                    )
                }
            },
        )

        supporting.forEach { song ->
            HomeHorizontalFadeCard(
                title = song.title,
                subtitle = song.artist,
                artworkUrl = song.artworkUrl,
                onClick = song.onClick,
                onLongClick = song.onLongClick,
                height = 72.dp,
                cornerRadius = radii.glassRow,
                titleSize = 15.sp,
                titleWeight = FontWeight.SemiBold,
                fallbackIcon = VibraIcons.MusicNote,
                trailing =
                    song.duration?.takeIf { it.isNotBlank() }?.let { dur ->
                        {
                            Text(
                                text = dur,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                                color = colors.muted,
                                maxLines = 1,
                            )
                        }
                    },
            )
        }
    }
}

/**
 * 7. Dedicated Podcast Block:
 * 2-column VIBRA cover tiles with adaptive [LocalVibraRadii] and `1 dp` `surfaceStroke` borders.
 */
@Composable
fun HomePodcastsCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    val visible = remember(items) { items.take(4) }
    if (visible.isEmpty()) return
    val cardRadius = LocalVibraRadii.current.glassCard

    if (visible.size == 1) {
        CompactMediaPill(
            card = visible.first(),
            modifier = modifier.fillMaxWidth(),
        )
    } else {
        val rows = remember(visible) { visible.chunked(2) }
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowItems.forEach { card ->
                        HomeEditorialCoverTile(
                            title = card.title,
                            subtitle = card.subtitle,
                            artworkUrl = card.artworkUrl,
                            onClick = card.onClick,
                            onLongClick = card.onLongClick,
                            kind = MediaCardKind.Podcast,
                            cornerRadius = cardRadius,
                            titleSize = 15.5.sp,
                            titleWeight = FontWeight.SemiBold,
                            fallbackIcon = VibraIcons.Mic,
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
}

enum class HomeContentMode {
    MUSIC,
    PODCASTS,
}

/**
 * Optional dual glass pill switcher (`Music · Podcasts`) shown at the top of Vibra Home
 * only when the user enables "Separate Music and Podcasts" in Settings › Homepage.
 */
@Composable
fun HomeContentModeToggle(
    selected: HomeContentMode,
    onSelect: (HomeContentMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(44.dp)
                .vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    role = VibraGlassRole.Content,
                )
                .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeModePillSegment(
            label = stringResource(R.string.vibra_home_tab_music),
            iconRes = VibraIcons.MusicNote,
            selected = selected == HomeContentMode.MUSIC,
            onClick = {
                if (selected != HomeContentMode.MUSIC) {
                    haptics.press()
                    onSelect(HomeContentMode.MUSIC)
                }
            },
            modifier = Modifier.weight(1f),
        )
        HomeModePillSegment(
            label = stringResource(R.string.vibra_home_tab_podcasts),
            iconRes = VibraIcons.Mic,
            selected = selected == HomeContentMode.PODCASTS,
            onClick = {
                if (selected != HomeContentMode.PODCASTS) {
                    haptics.press()
                    onSelect(HomeContentMode.PODCASTS)
                }
            },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HomeModePillSegment(
    label: String,
    iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val colorSpec = app.vibra.ui.motion.VibraMotion.fadeFast<Color>()
    val bg by animateColorAsState(
        targetValue = if (selected) colors.accent else Color.Transparent,
        animationSpec = colorSpec,
        label = "homeModeSegmentBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) colors.onAccent else colors.secondary,
        animationSpec = colorSpec,
        label = "homeModeSegmentFg",
    )
    Row(
        modifier =
            modifier
                .fillMaxHeight()
                .clip(CircleShape)
                .background(bg)
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style =
                MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
