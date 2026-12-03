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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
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
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = VibraMotion.press(),
        label = "compactMediaPillScale",
    )
    val pillShape = remember { RoundedCornerShape(14.dp) }
    val isArtist = card.kind == MediaCardKind.Artist
    val thumbShape = remember(isArtist) { if (isArtist) CircleShape else RoundedCornerShape(10.dp) }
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

    Row(
        modifier =
            modifier
                .height(56.dp)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = pillShape,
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
                ).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.clip(pillShape)
                .background(if (pressed) VibraNoir.TappedSurface else InnerPillFill)
                .border(1.dp, VibraNoir.SurfaceStroke, pillShape)
                .padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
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
                    .border(0.75.dp, VibraNoir.SurfaceStroke, thumbShape),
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
                color = VibraNoir.Accent,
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
                    tint = VibraNoir.Secondary,
                    modifier = Modifier.size(10.dp),
                )
                Text(
                    text = subText,
                    style =
                        MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                        ),
                    color = VibraNoir.Secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 2. Featured Spotlight / New Release:
 * Clean zero-border widescreen hero card with a single quiet eyebrow, bold title,
 * and one circular white Play CTA in the thumb zone.
 */
@Composable
fun HomeSpotlightCard(
    entry: HomeSpotlightEntry,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = VibraMotion.press(),
        label = "spotlightScale",
    )
    val cardShape = remember { RoundedCornerShape(22.dp) }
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
                }.vibraCardDropShadow(shape = cardShape, radius = 22.dp, offsetY = 8.dp, alpha = 0.72f)
                .clip(cardShape)
                .background(VibraNoir.SurfaceFallback)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = cardShape,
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
                Text(
                    text = kickerText,
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.0.sp,
                        ),
                    color = VibraNoir.Accent.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
                        color = VibraNoir.Accent,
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
                            color = VibraNoir.Accent.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                val playInteraction = remember { MutableInteractionSource() }
                val playPressed by playInteraction.collectIsPressedAsState()
                val playScale by animateFloatAsState(
                    targetValue = if (playPressed) 0.92f else 1f,
                    animationSpec = VibraMotion.press(),
                    label = "spotlightPlayFabScale",
                )
                Box(
                    modifier =
                        Modifier
                            .size(44.dp)
                            .graphicsLayer {
                                scaleX = playScale
                                scaleY = playScale
                            }.clip(CircleShape)
                            .background(VibraNoir.Accent)
                            .clickable(
                                interactionSource = playInteraction,
                                indication = null,
                                role = Role.Button,
                            ) {
                                haptics.press()
                                entry.onPlay()
                            }.semantics { contentDescription = playCd },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = VibraNoir.OnAccent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

/**
 * 3. Editorial Artist Showcase (Figma "Artist's Card" 59651:8653):
 * Full-width edge-to-edge heavy ultra-wide italic artist name behind an overlapping
 * zero-chrome Big 3 photo collage strictly of that artist's own releases (1 taller wide hero +
 * 2 large squares with real drop shadows), optionally followed by a 100% vertical
 * "Because you listen to {Artist}" section for related songs/artists (ZERO horizontal scroll).
 */
@Composable
fun HomeSimilarAnchorCard(
    anchor: HomeSimilarAnchor,
    modifier: Modifier = Modifier,
) {
    val picks = anchor.items.take(3)
    if (picks.size < 2) return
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
                    cornerRadius = 22.dp,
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
                            cornerRadius = 24.dp,
                            titleSize = 18.sp,
                            titleWeight = FontWeight.Bold,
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
                            cornerRadius = 24.dp,
                            titleSize = 18.sp,
                            titleWeight = FontWeight.Bold,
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
 * 4. Open Artist Strip:
 * Clean circular portraits directly on the Noir canvas (zero outer glass box, zero corner play
 * badge covering faces — long-press starts artist radio).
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
                    }.vibraCardDropShadow(shape = CircleShape, radius = 16.dp, offsetY = 6.dp, alpha = 0.58f)
                    .clip(CircleShape)
                    .background(Color(0xFF1A1A1E))
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        expansionShape = CircleShape,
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
                fallbackIcon = R.drawable.artist,
                modifier = Modifier.fillMaxSize(),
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
            color = VibraNoir.Accent.copy(alpha = 0.90f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.expansionElement(artist.name, "title"),
        )
    }
}

/**
 * 5. Open Duo / Trio Editorial Split (2–3 items):
 * Zero outer glass box, zero borders:
 * - 2 items: two large square editorial tiles side by side.
 * - 3 items: 1 wide hero + 2 large square tiles below.
 */
@Composable
fun HomeDuoSplitCard(
    items: List<HomeDuoItem>,
    modifier: Modifier = Modifier,
) {
    if (items.size < 2) return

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
                    cornerRadius = 22.dp,
                    titleSize = 17.sp,
                    titleWeight = FontWeight.Bold,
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
                cornerRadius = 22.dp,
                titleSize = 21.sp,
                titleWeight = FontWeight.ExtraBold,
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
                        cornerRadius = 22.dp,
                        titleSize = 16.sp,
                        titleWeight = FontWeight.Bold,
                        fallbackIcon = card.fallbackIcon,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private val InnerPillFill = Color(0x0DFFFFFF) // 5% white surface inside glass containers
private val SpotlightScrim =
    Brush.verticalGradient(
        0.0f to Color.Black.copy(alpha = 0.44f),
        0.28f to Color.Black.copy(alpha = 0.14f),
        0.55f to Color.Black.copy(alpha = 0.20f),
        1.0f to Color.Black.copy(alpha = 0.88f),
    )

/**
 * 6. Featured Songs Stack (Horizontal Player-style Solid-Fade Cards):
 * Highlighted lead track (94 dp tall with direct circular white Play CTA) stacked above
 * 2–3 sleek 72 dp horizontal fade song cards, all with real drop shadows and zero nested boxes.
 */
@Composable
fun HomeSongsFeaturedCard(
    songs: List<HomeSongEntry>,
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return
    val lead = songs.first()
    val supporting = songs.drop(1).take(3)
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
            cornerRadius = 22.dp,
            titleSize = 17.sp,
            titleWeight = FontWeight.ExtraBold,
            fallbackIcon = R.drawable.music_note,
            trailing = {
                Box(
                    modifier =
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(VibraNoir.Accent)
                            .semantics { contentDescription = playCd },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = VibraNoir.OnAccent,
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
                cornerRadius = 18.dp,
                titleSize = 15.sp,
                titleWeight = FontWeight.Bold,
                fallbackIcon = R.drawable.music_note,
                trailing =
                    song.duration?.takeIf { it.isNotBlank() }?.let { dur ->
                        {
                            Text(
                                text = dur,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                                color = VibraNoir.Accent.copy(alpha = 0.56f),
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
 * Open 2-column editorial tiles directly on the Noir canvas (its title lives in the
 * full-width [HomeEditorialSection] backdrop behind it).
 */
@Composable
fun HomePodcastsCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
    title: String? = null,
) {
    val visible = remember(items) { items.take(4) }
    if (visible.isEmpty()) return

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
                            cornerRadius = 22.dp,
                            titleSize = 15.5.sp,
                            titleWeight = FontWeight.Bold,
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
                .vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur)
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
    val bg by animateColorAsState(
        targetValue = if (selected) VibraNoir.Accent else Color.Transparent,
        label = "homeModeSegmentBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.OnAccent else VibraNoir.Secondary,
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
