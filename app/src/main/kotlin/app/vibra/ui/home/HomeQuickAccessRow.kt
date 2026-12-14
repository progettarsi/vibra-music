/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Album as LocalAlbum
import moe.rukamori.archivetune.db.entities.Playlist as LocalPlaylist
import moe.rukamori.archivetune.db.entities.Song as LocalSong
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem

internal const val HOME_QUICK_ACCESS_COVER_ASPECT_RATIO: Float = 1.16f

/**
 * Semantic tap behavior for Slot 0 Quick Access tiles:
 * - [DIRECT_SONG]: tapping starts playback immediately (replaces/updates queue).
 * - [ALBUM]: tapping opens the Album / Single / EP detail page.
 * - [PLAYLIST]: tapping opens the Playlist / Mix detail page.
 * - [PODCAST]: tapping opens or plays podcast content.
 */
internal enum class QuickAccessContentKind {
    DIRECT_SONG,
    ALBUM,
    PLAYLIST,
    PODCAST,
}

private fun MediaCardKind.toQuickAccessContentKind(): QuickAccessContentKind =
    when (this) {
        MediaCardKind.Song -> QuickAccessContentKind.DIRECT_SONG
        MediaCardKind.Album -> QuickAccessContentKind.ALBUM
        MediaCardKind.Playlist -> QuickAccessContentKind.PLAYLIST
        MediaCardKind.Podcast -> QuickAccessContentKind.PODCAST
        MediaCardKind.Artist -> QuickAccessContentKind.ALBUM
    }

/** Resolves the true Quick Access tap semantics directly from [target] (falling back to [fallbackKind]). */
internal fun resolveQuickAccessContentKind(
    target: HomeItemTarget,
    fallbackKind: MediaCardKind = MediaCardKind.Album,
): QuickAccessContentKind =
    when (target) {
        is HomeItemTarget.AlgoPick -> QuickAccessContentKind.DIRECT_SONG
        is HomeItemTarget.Local ->
            when (val item = target.item) {
                is LocalSong -> if (item.song.isPodcast) QuickAccessContentKind.PODCAST else QuickAccessContentKind.DIRECT_SONG
                is LocalAlbum -> QuickAccessContentKind.ALBUM
                is LocalPlaylist -> QuickAccessContentKind.PLAYLIST
                else -> fallbackKind.toQuickAccessContentKind()
            }
        is HomeItemTarget.YouTube ->
            when (val item = target.item) {
                is SongItem -> if (item.isPodcast) QuickAccessContentKind.PODCAST else QuickAccessContentKind.DIRECT_SONG
                is AlbumItem -> QuickAccessContentKind.ALBUM
                is PlaylistItem -> QuickAccessContentKind.PLAYLIST
                is PodcastItem, is EpisodeItem -> QuickAccessContentKind.PODCAST
                else -> fallbackKind.toQuickAccessContentKind()
            }
        is HomeItemTarget.Spotify ->
            when (target.item) {
                is SpotifyHomeFeedItem.Album -> QuickAccessContentKind.ALBUM
                is SpotifyHomeFeedItem.Playlist -> QuickAccessContentKind.PLAYLIST
                is SpotifyHomeFeedItem.Artist -> fallbackKind.toQuickAccessContentKind()
            }
        is HomeItemTarget.LocalRoute -> QuickAccessContentKind.PLAYLIST
        is HomeItemTarget.Browse -> fallbackKind.toQuickAccessContentKind()
    }

/**
 * Returns the canonical [VibraIcons] drawable rendered at `11.5.dp` to the left of the Quick Access
 * tile's subtitle/artist line so users immediately distinguish direct playback (note) from detail
 * navigation (album disc or playlist list).
 */
@DrawableRes
internal fun quickAccessBadgeIconRes(
    target: HomeItemTarget,
    fallbackKind: MediaCardKind = MediaCardKind.Album,
    artworkUrl: String? = null,
): Int =
    if (isLikedSongsArtworkUrl(artworkUrl) ||
        (target is HomeItemTarget.LocalRoute && target.route == "auto_playlist/liked")
    ) {
        VibraIcons.HeartFilled
    } else {
        when (resolveQuickAccessContentKind(target, fallbackKind)) {
            QuickAccessContentKind.DIRECT_SONG -> VibraIcons.MusicNote
            QuickAccessContentKind.ALBUM -> VibraIcons.Album
            QuickAccessContentKind.PLAYLIST -> VibraIcons.Playlist
            QuickAccessContentKind.PODCAST -> VibraIcons.Mic
        }
    }

/**
 * Slot 0 — Quick-Access 3-column horizontal strip directly under the "For You" hero:
 * - 3 equal columns, `14.dp` horizontal gap for breathable 2-line titles.
 * - Compact `1.16:1` covers using hardware-analytic [VibraShapes.HomeSmallCard] (Hybrid 1B).
 * - Clean artwork (no giant Play triangle overlay) + left-aligned 2-line title + uniform
 *   secondary subtitle prefixed by a discreet `11.5.dp` content-type icon.
 * - Strictly conditional on personal listening history (omitted on Cold Start).
 */
@Composable
internal fun HomeQuickAccessRow(
    block: HomeBlock.QuickAccessRow,
    onItemClick: (HomeItemTarget) -> Unit,
    onItemLongClick: (HomeItemTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (block.items.isEmpty()) return
    val colors = VibraTheme.colors
    val tileShape = VibraShapes.HomeSmallCard

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        block.items.take(3).forEach { card ->
            val secondaryMeta =
                card.subtitle?.takeIf { it.isNotBlank() }
                    ?: when (card.kind) {
                        MediaCardKind.Song -> stringResource(R.string.vibra_search_kind_song)
                        MediaCardKind.Album -> stringResource(R.string.vibra_search_kind_album)
                        MediaCardKind.Playlist -> stringResource(R.string.vibra_search_kind_playlist)
                        MediaCardKind.Artist -> stringResource(R.string.vibra_search_kind_artist)
                        MediaCardKind.Podcast -> stringResource(R.string.vibra_search_kind_podcast)
                    }
            val badgeIconRes =
                remember(card.target, card.kind, card.artworkUrl) {
                    quickAccessBadgeIconRes(
                        target = card.target,
                        fallbackKind = card.kind,
                        artworkUrl = card.artworkUrl,
                    )
                }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start,
            ) {
                HomeCoverTile(
                    card = card,
                    shape = tileShape,
                    aspectRatio = HOME_QUICK_ACCESS_COVER_ASPECT_RATIO,
                    artworkSizePx = 360,
                    showCenterPlayOverlay = false,
                    onClick = { onItemClick(card.target) },
                    onLongClick = { onItemLongClick(card.target) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(7.dp))
                Text(
                    text = card.title,
                    style =
                        MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 16.sp,
                        ),
                    color = VibraNoir.Accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = painterResource(badgeIconRes),
                        contentDescription = null,
                        tint = colors.secondary,
                        modifier = Modifier.size(11.5.dp),
                    )
                    Text(
                        text = secondaryMeta,
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 14.sp,
                            ),
                        color = colors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        val missing = (3 - block.items.size).coerceAtLeast(0)
        repeat(missing) {
            Spacer(Modifier.weight(1f))
        }
    }
}
