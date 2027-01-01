/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import app.vibra.ui.theme.VibraShapes
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import app.vibra.ui.components.MediaMenuHeader
import app.vibra.ui.components.MediaMenuLayout
import app.vibra.ui.components.MediaMenuRow
import app.vibra.ui.components.MediaMenuSheet
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.ui.component.NewAction

/**
 * 3-column base grid (`5.dp` gap) covering all five reference variants:
 * - [ThreeColVariant.ARTISTS]: circular avatars (`3×1` only) + 1 dp hairline stroke + centered artist name below.
 * - [ThreeColVariant.EDITORIAL_PORTRAIT]: semivertical portrait (`aspectRatio = 0.84f`) covers for
 *   Editorial Playlists with baked titles (ref. *DISCOVER WEEKLY / Happy Hits! / Raptopia*): ZERO text, ZERO scrim.
 * - [ThreeColVariant.EDITORIAL_MIXES]: square `12.dp` covers for personal mixes with ZERO external text.
 * - [ThreeColVariant.PODCASTS]: square `12.dp` covers + mandatory `"Podcast"` pill badge + external `[Mic] Title`.
 * - [ThreeColVariant.MEDIA]: square `12.dp` covers (Albums / User Playlists) + external `[Category Icon] Title`
 *   (suppressed when baked title).
 */
@Composable
internal fun HomeThreeColGrid(
    block: HomeBlock.ThreeColGrid,
    showSectionTitles: Boolean,
    onItemClick: (HomeItemTarget) -> Unit,
    onItemLongClick: (HomeItemTarget) -> Unit,
    onBrowse: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (block.items.isEmpty()) return
    val radii = LocalVibraRadii.current
    val shape = if (block.variant == ThreeColVariant.ARTISTS) CircleShape else radii.homeSmallCardShape
    val tileAspectRatio =
        when (block.variant) {
            ThreeColVariant.EDITORIAL_PORTRAIT -> 0.84f
            ThreeColVariant.ARTISTS,
            ThreeColVariant.EDITORIAL_MIXES,
            ThreeColVariant.PODCASTS,
            ThreeColVariant.MEDIA,
            -> 1f
        }
    val hasExternalCaption =
        block.variant != ThreeColVariant.EDITORIAL_MIXES &&
            block.variant != ThreeColVariant.EDITORIAL_PORTRAIT
    val rowGap = if (hasExternalCaption) 12.dp else VibraDimens.HomeIntraSectionGap
    val rows = remember(block.items) { block.items.chunked(3) }

    HomeBlockSectionWrapper(
        header = block.sectionHeader,
        showSectionTitles = showSectionTitles,
        onBrowse = onBrowse,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(rowGap),
        ) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(VibraDimens.HomeIntraSectionGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    rowItems.forEach { card ->
                        val showCaption =
                            when (block.variant) {
                                ThreeColVariant.EDITORIAL_MIXES,
                                ThreeColVariant.EDITORIAL_PORTRAIT,
                                -> false
                                ThreeColVariant.ARTISTS, ThreeColVariant.PODCASTS -> true
                                ThreeColVariant.MEDIA -> !card.hasBakedArtworkTitle
                            }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            HomeCoverTile(
                                card = card,
                                shape = shape,
                                aspectRatio = tileAspectRatio,
                                artworkSizePx = 360,
                                showPodcastPill = block.variant == ThreeColVariant.PODCASTS || card.isPodcast,
                                onClick = { onItemClick(card.target) },
                                onLongClick = { onItemLongClick(card.target) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (showCaption) {
                                Spacer(Modifier.height(6.dp))
                                HomeExternalTitleRow(
                                    title = card.title,
                                    kind = card.kind,
                                    artworkUrl = card.artworkUrl,
                                    showCategoryIcon = block.variant != ThreeColVariant.ARTISTS,
                                )
                            }
                        }
                    }
                    repeat((3 - rowItems.size).coerceAtLeast(0)) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * Asymmetric Bento 1+2 block (ref. *Non è solo SWAG* left tall 2-row card + *Orbit Orbit* &
 * *carattere sp...* right stacked cards, `5.dp` gap):
 * - Single-pass width-derived height math inside `Layout` (ZERO `BoxWithConstraints` / `IntrinsicSize`).
 * - Internal bottom dark scrim + left-aligned white title (+ muted artist subtitle + category icon
 *   on non-baked cards; suppressed on editorial baked-title artwork).
 */
@Composable
internal fun HomeBentoOnePlusTwo(
    block: HomeBlock.BentoOnePlusTwo,
    showSectionTitles: Boolean,
    onItemClick: (HomeItemTarget) -> Unit,
    onItemLongClick: (HomeItemTarget) -> Unit,
    onBrowse: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = LocalVibraRadii.current
    val gap = VibraDimens.HomeIntraSectionGap
    val leadShape = remember(radii) { VibraShapes.adaptive((radii.homeSmallCard + 2.dp).coerceAtMost(radii.glassCard)) }
    val secondaryShape = VibraShapes.HomeSmallCard

    HomeBlockSectionWrapper(
        header = block.sectionHeader,
        showSectionTitles = showSectionTitles,
        onBrowse = onBrowse,
        modifier = modifier,
    ) {
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                HomeCoverTile(
                    card = block.lead,
                    shape = leadShape,
                    aspectRatio = null,
                    artworkSizePx = 540,
                    showInternalCategoryIcon = !block.lead.hasBakedArtworkTitle,
                    internalTitle = if (block.lead.hasBakedArtworkTitle) null else block.lead.title,
                    internalSubtitle = if (block.lead.hasBakedArtworkTitle) null else block.lead.subtitle,
                    internalTitleSize = 19.sp,
                    internalTitleWeight = FontWeight.Bold,
                    internalPaddingHorizontal = 13.dp,
                    internalPaddingVertical = 12.dp,
                    onClick = { onItemClick(block.lead.target) },
                    onLongClick = { onItemLongClick(block.lead.target) },
                )
                HomeCoverTile(
                    card = block.secondaryTop,
                    shape = secondaryShape,
                    aspectRatio = null,
                    artworkSizePx = 360,
                    showInternalCategoryIcon = !block.secondaryTop.hasBakedArtworkTitle,
                    internalTitle = if (block.secondaryTop.hasBakedArtworkTitle) null else block.secondaryTop.title,
                    internalSubtitle = null,
                    internalTitleSize = 15.sp,
                    internalTitleWeight = FontWeight.Bold,
                    internalPaddingHorizontal = 11.dp,
                    internalPaddingVertical = 9.dp,
                    onClick = { onItemClick(block.secondaryTop.target) },
                    onLongClick = { onItemLongClick(block.secondaryTop.target) },
                )
                HomeCoverTile(
                    card = block.secondaryBottom,
                    shape = secondaryShape,
                    aspectRatio = null,
                    artworkSizePx = 360,
                    showInternalCategoryIcon = !block.secondaryBottom.hasBakedArtworkTitle,
                    internalTitle = if (block.secondaryBottom.hasBakedArtworkTitle) null else block.secondaryBottom.title,
                    internalSubtitle = null,
                    internalTitleSize = 15.sp,
                    internalTitleWeight = FontWeight.Bold,
                    internalPaddingHorizontal = 11.dp,
                    internalPaddingVertical = 9.dp,
                    onClick = { onItemClick(block.secondaryBottom.target) },
                    onLongClick = { onItemLongClick(block.secondaryBottom.target) },
                )
            },
        ) { measurables, constraints ->
            val maxW = constraints.maxWidth
            val gapPx = gap.roundToPx()
            val leftW = ((maxW - gapPx) * 0.56f).roundToInt().coerceAtLeast(0)
            val rightW = (maxW - gapPx - leftW).coerceAtLeast(0)
            val totalH =
                (leftW * 1.08f)
                    .roundToInt()
                    .coerceIn(196.dp.roundToPx(), 248.dp.roundToPx())
            val rightTopH = ((totalH - gapPx) / 2).coerceAtLeast(0)
            val rightBottomH = (totalH - gapPx - rightTopH).coerceAtLeast(0)

            val leadPlaceable = measurables[0].measure(Constraints.fixed(leftW, totalH))
            val topPlaceable = measurables[1].measure(Constraints.fixed(rightW, rightTopH))
            val bottomPlaceable = measurables[2].measure(Constraints.fixed(rightW, rightBottomH))

            layout(maxW, totalH) {
                leadPlaceable.placeRelative(0, 0)
                topPlaceable.placeRelative(leftW + gapPx, 0)
                bottomPlaceable.placeRelative(leftW + gapPx, rightTopH + gapPx)
            }
        }
    }
}

/**
 * Rhythmic layout variants (`1×2`, `2×2`, `1×1`) keeping `5.dp` internal cadence and breaking
 * 3-column grid repetition.
 */
@Composable
internal fun HomeRhythmicGrid(
    block: HomeBlock.RhythmicGrid,
    showSectionTitles: Boolean,
    onItemClick: (HomeItemTarget) -> Unit,
    onItemLongClick: (HomeItemTarget) -> Unit,
    onBrowse: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (block.items.isEmpty()) return
    val radii = LocalVibraRadii.current
    val gap = VibraDimens.HomeIntraSectionGap

    HomeBlockSectionWrapper(
        header = block.sectionHeader,
        showSectionTitles = showSectionTitles,
        onBrowse = onBrowse,
        modifier = modifier,
    ) {
        when (block.variant) {
            RhythmicVariant.SOLO_1X1 -> {
                val card = block.items.first()
                HomeCoverTile(
                    card = card,
                    shape = radii.glassCardShape,
                    aspectRatio = 1.6f,
                    artworkSizePx = 640,
                    showInternalCategoryIcon = !card.hasBakedArtworkTitle,
                    internalTitle = if (card.hasBakedArtworkTitle) null else card.title,
                    internalSubtitle = if (card.hasBakedArtworkTitle) null else card.subtitle,
                    internalTitleSize = 20.sp,
                    internalTitleWeight = FontWeight.Bold,
                    internalPaddingHorizontal = 16.dp,
                    internalPaddingVertical = 14.dp,
                    onClick = { onItemClick(card.target) },
                    onLongClick = { onItemLongClick(card.target) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            RhythmicVariant.DUO_1X2 -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    block.items.take(2).forEach { card ->
                        HomeCoverTile(
                            card = card,
                            shape = radii.homeSmallCardShape,
                            aspectRatio = 1f,
                            artworkSizePx = 440,
                            showInternalCategoryIcon = !card.hasBakedArtworkTitle,
                            internalTitle = if (card.hasBakedArtworkTitle) null else card.title,
                            internalSubtitle = if (card.hasBakedArtworkTitle) null else card.subtitle,
                            internalTitleSize = 15.5.sp,
                            internalTitleWeight = FontWeight.Bold,
                            internalPaddingHorizontal = 12.dp,
                            internalPaddingVertical = 10.dp,
                            onClick = { onItemClick(card.target) },
                            onLongClick = { onItemLongClick(card.target) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (block.items.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            RhythmicVariant.QUAD_2X2 -> {
                val rows = remember(block.items) { block.items.take(4).chunked(2) }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    rows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            rowItems.forEach { card ->
                                HomeCoverTile(
                                    card = card,
                                    shape = radii.homeSmallCardShape,
                                    aspectRatio = 1f,
                                    artworkSizePx = 400,
                                    showInternalCategoryIcon = !card.hasBakedArtworkTitle,
                                    internalTitle = if (card.hasBakedArtworkTitle) null else card.title,
                                    internalSubtitle = if (card.hasBakedArtworkTitle) null else card.subtitle,
                                    internalTitleSize = 15.sp,
                                    internalTitleWeight = FontWeight.Bold,
                                    internalPaddingHorizontal = 11.dp,
                                    internalPaddingVertical = 9.dp,
                                    onClick = { onItemClick(card.target) },
                                    onLongClick = { onItemLongClick(card.target) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Minimal native Vibra contextual bottom sheet shown when a long-pressed Spotify Home item
 * cannot be resolved to a standard YouTube or local Playlist menu (Decision 4).
 */
@Composable
internal fun HomeSpotifyFallbackSheet(
    item: SpotifyHomeFeedItem,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val title =
        when (item) {
            is SpotifyHomeFeedItem.Playlist -> item.name
            is SpotifyHomeFeedItem.Album -> item.name
            is SpotifyHomeFeedItem.Artist -> item.name
        }
    val subtitle = item.subtitleText().orEmpty()
    val artworkUrl =
        when (item) {
            is SpotifyHomeFeedItem.Playlist -> item.imageUrl
            is SpotifyHomeFeedItem.Album -> item.imageUrl
            is SpotifyHomeFeedItem.Artist -> item.imageUrl
        }
    val shareUrl =
        when (item) {
            is SpotifyHomeFeedItem.Playlist -> "https://open.spotify.com/playlist/${item.id}"
            is SpotifyHomeFeedItem.Album -> "https://open.spotify.com/album/${item.id}"
            is SpotifyHomeFeedItem.Artist -> "https://open.spotify.com/artist/${item.id}"
        }
    val isArtist = item is SpotifyHomeFeedItem.Artist
    val actions =
        listOf(
            NewAction(
                icon = {
                    Icon(
                        painter = painterResource(if (isArtist) VibraIcons.Radio else VibraIcons.Play),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                },
                text = stringResource(if (isArtist) R.string.start_radio else R.string.play),
                onClick = {
                    onPlay()
                    onDismiss()
                },
            ),
            NewAction(
                icon = {
                    Icon(
                        painter = painterResource(VibraIcons.Share),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                },
                text = stringResource(R.string.share),
                onClick = {
                    val intent =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareUrl)
                        }
                    context.startActivity(Intent.createChooser(intent, null))
                    onDismiss()
                },
            ),
        )

    MediaMenuSheet(
        layout = MediaMenuLayout.Expanded,
        header = {
            MediaMenuHeader(
                title = title,
                subtitle = subtitle,
                artworkUrl = artworkUrl,
                layout = MediaMenuLayout.Compact,
                onPlay = {
                    onPlay()
                    onDismiss()
                },
                artworkShape = if (isArtist) CircleShape else LocalVibraRadii.current.homeSmallCardShape,
            )
        },
        actions = actions,
    ) {
        val openLabel =
            when (item) {
                is SpotifyHomeFeedItem.Playlist -> stringResource(R.string.vibra_search_open_playlist)
                is SpotifyHomeFeedItem.Album -> stringResource(R.string.vibra_search_open_album)
                is SpotifyHomeFeedItem.Artist -> stringResource(R.string.vibra_search_open_artist)
            }
        val openIcon =
            when (item) {
                is SpotifyHomeFeedItem.Playlist -> VibraIcons.List
                is SpotifyHomeFeedItem.Album -> VibraIcons.Album
                is SpotifyHomeFeedItem.Artist -> VibraIcons.User
            }
        MediaMenuRow(
            headlineContent = { Text(openLabel) },
            leadingContent = {
                Icon(
                    painter = painterResource(openIcon),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            },
            modifier =
                Modifier.clickable {
                    onOpen()
                    onDismiss()
                },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

/** Native contextual sheet for long-pressed Podcast / Episode items on the Homepage. */
@Composable
internal fun HomePodcastFallbackSheet(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    shareUrl: String?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val actions =
        buildList {
            add(
                NewAction(
                    icon = {
                        Icon(
                            painter = painterResource(VibraIcons.Play),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    text = stringResource(R.string.play),
                    onClick = {
                        onPlay()
                        onDismiss()
                    },
                ),
            )
            if (!shareUrl.isNullOrBlank()) {
                add(
                    NewAction(
                        icon = {
                            Icon(
                                painter = painterResource(VibraIcons.Share),
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                            )
                        },
                        text = stringResource(R.string.share),
                        onClick = {
                            val intent =
                                Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareUrl)
                                }
                            context.startActivity(Intent.createChooser(intent, null))
                            onDismiss()
                        },
                    ),
                )
            }
        }

    MediaMenuSheet(
        layout = MediaMenuLayout.Expanded,
        header = {
            MediaMenuHeader(
                title = title,
                subtitle = subtitle,
                artworkUrl = artworkUrl,
                layout = MediaMenuLayout.Compact,
                onPlay = {
                    onPlay()
                    onDismiss()
                },
                artworkShape = LocalVibraRadii.current.homeSmallCardShape,
            )
        },
        actions = actions,
    ) {
        MediaMenuRow(
            headlineContent = { Text(stringResource(R.string.vibra_home_tab_podcasts)) },
            leadingContent = {
                Icon(
                    painter = painterResource(VibraIcons.Mic),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            },
            modifier =
                Modifier.clickable {
                    onOpen()
                    onDismiss()
                },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}
