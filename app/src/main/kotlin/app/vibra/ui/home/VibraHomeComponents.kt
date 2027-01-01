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
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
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
 * VIBRA Editorial Collage (1 wide hero + 2 large squares):
 * Uses adaptive [LocalVibraRadii] and `1 dp` [VibraTheme.colors.surfaceStroke] borders on every cover.
 */
@Composable
fun HomeLargeGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val hero = items.first()
    val pair = items.drop(1).take(2)
    val cardRadius = LocalVibraRadii.current.glassCard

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
            cornerRadius = cardRadius,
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
                        cornerRadius = cardRadius,
                        titleSize = 16.sp,
                        titleWeight = FontWeight.SemiBold,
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
 * Horizontal VIBRA Glass Fade Song Cards:
 * Each track uses VIBRA's frosted glass surface (`20 dp` blur + `1 dp` `surfaceStroke`) with
 * full-bleed left artwork dissolving smoothly into the cover tint or base Noir glass surface.
 */
@Composable
fun HomeSongsCard(
    songs: List<HomeSongEntry>,
    modifier: Modifier = Modifier,
) {
    if (songs.isEmpty()) return
    val colors = VibraTheme.colors
    val rowRadius = LocalVibraRadii.current.glassCard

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
                cornerRadius = rowRadius,
                titleSize = 15.5.sp,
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
 * Compact 2-column × 3-row Quick Dialer (always pinned first right under "For You", no section title):
 * Horizontal frosted glass pills sampling the shared single-pass backdrop blur using VIBRA's
 * standard Noir glass surface (`VibraTheme.colors.surface`), hardware [RoundedCornerShape]
 * (Hybrid 1B), and 2-line readable titles without truncation.
 */
@Composable
fun HomeQuickGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    if (items.size < 2) return
    val visible = remember(items) { items.take(6) }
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
                rowItems.forEach { item ->
                    HomeQuickDialPill(
                        item = item,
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

@Composable
private fun HomeQuickDialPill(
    item: HomeMediaCard,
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
        label = "quickDialPillScale",
    )
    val pillShape = radii.glassRowShape
    val isArtist = item.kind == MediaCardKind.Artist
    val thumbShape = if (isArtist) CircleShape else radii.glassThumbShape
    val surfaceFill = if (pressed) colors.contentGlassTapped else Color.Unspecified

    Row(
        modifier =
            modifier
                .heightIn(min = 58.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.vibraGlassSurface(
                    shape = pillShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = surfaceFill,
                    role = VibraGlassRole.Content,
                ).combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = pillShape,
                    bounce = false,
                    onClick = {
                        haptics.press()
                        item.onClick()
                    },
                    onLongClick =
                        item.onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ).padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VibraArtwork(
            url = item.artworkUrl,
            shape = thumbShape,
            contentDescription = null,
            sizePx = SmallArtworkPx,
            fallbackIcon = item.fallbackIcon,
            modifier =
                Modifier
                    .size(46.dp)
                    .border(0.75.dp, colors.surfaceStroke, thumbShape),
        )
        Text(
            text = item.title,
            style =
                MaterialTheme.typography.titleSmall.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 16.sp,
                ),
            color = colors.accent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f)
                    .expansionElement(item.title, "title"),
        )
    }
}

/**
 * VIBRA Mix & Radio Block:
 * Pairs a tall Horizontal Glass Fade Hero Mix Card (with a frosted VIBRA glass Play pill)
 * above 2 clean square cover tiles with external labels below so artwork typography stays uncluttered.
 */
@Composable
fun HomeMixGridCard(
    primary: HomeMixEntry,
    secondary: List<HomeMixEntry>,
    modifier: Modifier = Modifier,
) {
    val pair = remember(secondary) { secondary.take(2) }
    val colors = VibraTheme.colors
    val cardRadius = LocalVibraRadii.current.glassCard
    val playLabel = stringResource(R.string.play)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HomeHorizontalFadeCard(
            title = primary.label,
            subtitle = primary.subtitle,
            eyebrow = null,
            artworkUrl = primary.artworkUrl,
            onClick = primary.onClick,
            onLongClick = primary.onLongClick,
            height = 132.dp,
            cornerRadius = cardRadius,
            titleSize = 19.sp,
            titleWeight = FontWeight.Bold,
            titleMaxLines = 2,
            tintStrength = 1.0f,
            fallbackIcon = VibraIcons.Playlist,
            bottomAction = {
                Row(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(colors.badgeFill, CircleShape)
                            .border(1.dp, colors.surfaceStroke, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = playLabel,
                        style =
                            MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 14.sp,
                            ),
                        color = colors.accent,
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
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HomeEditorialCoverTile(
                            title = "",
                            artworkDescription = entry.label,
                            artworkUrl = entry.artworkUrl,
                            onClick = entry.onClick,
                            onLongClick = entry.onLongClick,
                            kind = MediaCardKind.Playlist,
                            cornerRadius = cardRadius,
                            fallbackIcon = VibraIcons.Playlist,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = entry.label,
                            style =
                                MaterialTheme.typography.titleSmall.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 18.sp,
                                ),
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .padding(horizontal = 2.dp)
                                    .expansionElement(entry.label, "title"),
                        )
                    }
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * 2×2 VIBRA cover grid using adaptive [LocalVibraRadii] and `1 dp` [VibraTheme.colors.surfaceStroke].
 */
@Composable
fun HomeQuadGridCard(
    items: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    val cells = remember(items) { items.take(4) }
    if (cells.isEmpty()) return
    val rows = remember(cells) { cells.chunked(2) }
    val cardRadius = LocalVibraRadii.current.glassCard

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
                        cornerRadius = cardRadius,
                        titleSize = 16.sp,
                        titleWeight = FontWeight.SemiBold,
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
                .vibraGlassSurface(
                    shape = cardShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    role = VibraGlassRole.Content,
                )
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
            val rowScaleState =
                animateFloatAsState(
                    targetValue = if (rowPressed) 0.985f else 1f,
                    animationSpec = VibraMotion.press(),
                    label = "homeUpcomingRowScale_${release.id}",
                )

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val s = rowScaleState.value
                            scaleX = s
                            scaleY = s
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
                val strokeColor = VibraTheme.colors.surfaceStroke
                Box(
                    modifier =
                        Modifier
                            .size(46.dp)
                            .clip(coverShape)
                            .border(0.75.dp, strokeColor, coverShape),
                ) {
                    VibraArtwork(
                        url = release.artworkUrl,
                        shape = coverShape,
                        sizePx = SmallArtworkPx,
                        fallbackIcon = VibraIcons.Album,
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
                            .border(0.75.dp, strokeColor, CircleShape)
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
                                color = if (isReminded) Color.Transparent else strokeColor,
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
