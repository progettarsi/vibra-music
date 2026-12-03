/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.home

import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.canvas.FollowedArtistUpcoming
import app.vibra.canvas.UpcomingRelease
import app.vibra.canvas.UpcomingReleaseKind
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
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
    val artworkUrl: String?,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
    val duration: String? = null,
    val isExplicit: Boolean = false,
)

@Immutable
data class HomeMixEntry(
    val id: String,
    val label: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

/**
 * Editorial Collage (1 wide hero + 2 large squares):
 * Zero outer glass box, zero perimeter borders, crisp legible titles on every release.
 */
@Composable
fun HomeLargeGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val hero = items.first()
    val pair = items.drop(1).take(2)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HomeEditorialCoverTile(
            title = hero.title,
            subtitle = hero.subtitle,
            artworkUrl = hero.artworkUrl,
            onClick = hero.onClick,
            onLongClick = hero.onLongClick,
            kind = hero.kind,
            cornerRadius = 22.dp,
            titleSize = 21.sp,
            titleWeight = FontWeight.ExtraBold,
            centeredTitle = true,
            fallbackIcon = hero.fallbackIcon,
            aspectRatio = null,
            modifier = Modifier.fillMaxWidth().height(164.dp),
        )

        if (pair.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { card ->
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
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Horizontal Player-style Solid-Fade Song Cards:
 * Each track is a sleek, zero-nested-frame horizontal card whose full-bleed left artwork melts
 * cleanly into a rich dark tint (with automatic fallback to VIBRA base Noir for bright covers).
 */
@Composable
fun HomeSongsCard(
    songs: List<HomeSongEntry>,
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        songs.forEach { song ->
            HomeHorizontalFadeCard(
                title = song.title,
                subtitle = song.artist,
                artworkUrl = song.artworkUrl,
                onClick = song.onClick,
                onLongClick = song.onLongClick,
                height = 74.dp,
                cornerRadius = 20.dp,
                titleSize = 15.5.sp,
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
 * 3×3 Quick Picks Speed-Dial grid (always pinned first right under "For You", no section title):
 * Restores the crisp 3×3 grid inside a shadowed glass container with clean rounded tiles.
 */
@Composable
fun HomeQuickGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    if (items.size < 3) return
    val visible = remember(items) { items.take(9) }
    val rows = remember(visible) { visible.chunked(3) }
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val tileRadius = radii.inset(radii.glassCard, 10.dp)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraCardDropShadow(shape = cardShape, radius = 22.dp, offsetY = 8.dp, alpha = 0.68f)
                .vibraGlassSurface(shape = cardShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                for (col in 0 until 3) {
                    val item = rowItems.getOrNull(col)
                    if (item != null) {
                        VibraAlbumCover(
                            title = item.title,
                            subtitle = null,
                            artworkUrl = item.artworkUrl,
                            onClick = item.onClick,
                            onLongClick = item.onLongClick,
                            kind = item.kind,
                            compact = false,
                            cornerRadius = tileRadius,
                            titleSize = 12.sp,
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
 * Editorial Mix & Radio Card:
 * Distinct identity from Artist cards — pairs a tall Horizontal Player-fade Hero Mix Card
 * (with direct Play pill) above 2 large square secondary mix cards, all with real drop shadows.
 */
@Composable
fun HomeMixGridCard(
    primary: HomeMixEntry,
    secondary: List<HomeMixEntry>,
    modifier: Modifier = Modifier,
) {
    val pair = remember(secondary) { secondary.take(2) }
    val playLabel = stringResource(R.string.play)
    val mixEyebrow = stringResource(R.string.vibra_home_section_mixes)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HomeHorizontalFadeCard(
            title = primary.label,
            subtitle = primary.subtitle,
            eyebrow = mixEyebrow,
            artworkUrl = primary.artworkUrl,
            onClick = primary.onClick,
            onLongClick = primary.onLongClick,
            height = 132.dp,
            cornerRadius = 24.dp,
            titleSize = 19.sp,
            titleWeight = FontWeight.ExtraBold,
            titleMaxLines = 2,
            fallbackIcon = R.drawable.queue_music,
            bottomAction = {
                Row(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(VibraNoir.Accent)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = VibraNoir.OnAccent,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = playLabel,
                        style =
                            MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 14.sp,
                            ),
                        color = VibraNoir.OnAccent,
                        maxLines = 1,
                    )
                }
            },
        )
        if (pair.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pair.forEach { entry ->
                    HomeEditorialCoverTile(
                        title = entry.label,
                        artworkUrl = entry.artworkUrl,
                        onClick = entry.onClick,
                        onLongClick = entry.onLongClick,
                        kind = MediaCardKind.Playlist,
                        cornerRadius = 22.dp,
                        titleSize = 16.sp,
                        titleWeight = FontWeight.Bold,
                        fallbackIcon = R.drawable.queue_music,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Open 2×2 editorial cover block directly on Noir canvas (zero outer glass box, zero borders).
 */
@Composable
fun HomeQuadGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    val cells = remember(items) { items.take(4) }
    if (cells.isEmpty()) return
    val rows = remember(cells) { cells.chunked(2) }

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
                        kind = card.kind,
                        cornerRadius = 22.dp,
                        titleSize = 16.sp,
                        titleWeight = FontWeight.Bold,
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
                        .clip(CircleShape)
                        .clickable(onClick = onSeeAll)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Compact Noir glass Home block listing announced upcoming releases from followed artists,
 * with a countdown badge and a direct release-day reminder toggle on every row.
 */
@Composable
fun HomeUpcomingReleasesCard(
    items: List<FollowedArtistUpcoming>,
    remindedIds: Set<String>,
    onOpenArtist: (String) -> Unit,
    onToggleReminder: (UpcomingRelease) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val coverShape = radii.glassThumbShape
    val rowShape = radii.glassTileShape
    val today = remember { LocalDate.now() }
    val locale = remember { Locale.getDefault() }
    val haptics = rememberVibraHaptics()

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(shape = cardShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.vibra_home_upcoming_releases),
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                color = VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.vibra_home_upcoming_following),
                style =
                    MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                color = VibraNoir.Muted,
                maxLines = 1,
            )
        }

        items.forEach { entry ->
            val release = entry.release
            val isReminded = release.id in remindedIds
            val daysRemaining = remember(release.releaseDate, today) { release.daysUntil(today) }

            val countdownPill =
                when {
                    daysRemaining != null && daysRemaining <= 1L ->
                        stringResource(R.string.vibra_artist_upcoming_tomorrow)

                    daysRemaining != null ->
                        pluralStringResource(
                            R.plurals.vibra_home_upcoming_days_short,
                            daysRemaining.toInt(),
                            daysRemaining.toInt(),
                        )

                    release.releaseYearMonth != null ->
                        remember(release.releaseYearMonth, locale) {
                            release.releaseYearMonth
                                .format(DateTimeFormatter.ofPattern("MMM yy", locale))
                                .replaceFirstChar { it.titlecase(locale) }
                        }

                    else -> stringResource(R.string.vibra_artist_upcoming_release)
                }

            val kindLabel =
                when (release.kind) {
                    UpcomingReleaseKind.ALBUM -> stringResource(R.string.vibra_artist_upcoming_album)
                    UpcomingReleaseKind.EP -> stringResource(R.string.ep)
                    UpcomingReleaseKind.SINGLE -> stringResource(R.string.release_type_single)
                }
            val shortDate =
                remember(release.releaseDate, locale) {
                    release.releaseDate?.format(DateTimeFormatter.ofPattern("d MMM", locale))
                }
            val subtitle =
                remember(entry.artistName, kindLabel, shortDate) {
                    listOfNotNull(entry.artistName.takeIf { it.isNotBlank() }, kindLabel, shortDate)
                        .joinToString(" · ")
                }

            val rowInteraction = remember { MutableInteractionSource() }
            val rowPressed by rowInteraction.collectIsPressedAsState()
            val rowScale by animateFloatAsState(
                targetValue = if (rowPressed) 0.985f else 1f,
                animationSpec = VibraMotion.press(),
                label = "homeUpcomingRowScale_${release.id}",
            )

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            scaleX = rowScale
                            scaleY = rowScale
                        }.clip(rowShape)
                        .clickable(
                            interactionSource = rowInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                onOpenArtist(entry.artistId)
                            },
                        ).padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(46.dp)
                            .clip(coverShape)
                            .border(0.75.dp, VibraNoir.SurfaceStroke, coverShape),
                ) {
                    VibraArtwork(
                        url = release.artworkUrl,
                        shape = coverShape,
                        sizePx = SmallArtworkPx,
                        fallbackIcon = R.drawable.album,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = release.title,
                        style =
                            MaterialTheme.typography.titleMedium.copy(
                                fontSize = 14.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                            ),
                        color = VibraNoir.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(0.75.dp, VibraNoir.SurfaceStroke, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = countdownPill.uppercase(locale),
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.4.sp,
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                    )
                }

                val bellFill by animateColorAsState(
                    targetValue = if (isReminded) VibraNoir.Accent else Color.White.copy(alpha = 0.10f),
                    animationSpec = Liquid.effects(),
                    label = "homeUpcomingBellFill_${release.id}",
                )
                val bellTint by animateColorAsState(
                    targetValue = if (isReminded) VibraNoir.Back else VibraNoir.Accent,
                    animationSpec = Liquid.effects(),
                    label = "homeUpcomingBellTint_${release.id}",
                )
                val bellLabel =
                    stringResource(
                        if (isReminded) R.string.vibra_upcoming_reminded else R.string.vibra_upcoming_remind_me,
                    )

                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(bellFill)
                            .border(
                                width = 0.75.dp,
                                color = if (isReminded) Color.Transparent else VibraNoir.SurfaceStroke,
                                shape = CircleShape,
                            ).clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    haptics.tick()
                                    onToggleReminder(release)
                                },
                            ).semantics { contentDescription = bellLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(if (isReminded) VibraIcons.Check else VibraIcons.Bell),
                        contentDescription = null,
                        tint = bellTint,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}
