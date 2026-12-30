/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.extensions

import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.BrowseResult
import moe.rukamori.archivetune.innertube.pages.HomePage

fun LocalItem.hasBlockedArtist(blockedArtistIds: Set<String> = emptySet()): Boolean =
    when (this) {
        is Song -> artists.any { it.blockedAt != null || it.id in blockedArtistIds }
        is Album -> artists.any { it.blockedAt != null || it.id in blockedArtistIds }
        is Artist -> artist.blockedAt != null || artist.id in blockedArtistIds
        else -> false
    }

fun <T : LocalItem> List<T>.filterBlockedLocalArtists(blockedArtistIds: Set<String> = emptySet()): List<T> =
    filterNot { it.hasBlockedArtist(blockedArtistIds) }

fun <T : YTItem> List<T>.filterBlockedArtists(blockedArtistIds: Set<String>): List<T> {
    if (blockedArtistIds.isEmpty()) return this

    return filter { item ->
        when (item) {
            is ArtistItem -> item.id !in blockedArtistIds
            is SongItem -> item.artists.none { it.id in blockedArtistIds }
            is AlbumItem -> item.artists.orEmpty().none { it.id in blockedArtistIds }
            is PlaylistItem -> item.author?.id !in blockedArtistIds
            is PodcastItem -> item.author?.id !in blockedArtistIds
            is EpisodeItem -> item.podcast?.id !in blockedArtistIds
        }
    }
}

fun HomePage.Section.filterBlockedArtists(blockedArtistIds: Set<String>): HomePage.Section {
    if (blockedArtistIds.isEmpty()) return this
    val filteredItems = items.filterBlockedArtists(blockedArtistIds)
    if (featuredCards.isEmpty()) {
        return copy(items = filteredItems)
    }
    val visibleIds = filteredItems.mapTo(mutableSetOf(), YTItem::id)
    return copy(
        items = filteredItems,
        featuredCards = featuredCards.map { card -> card.copy(itemIds = card.itemIds.filter(visibleIds::contains)) },
    )
}

fun HomePage.filterBlockedArtists(blockedArtistIds: Set<String>): HomePage {
    if (blockedArtistIds.isEmpty()) return this
    return copy(
        sections =
            sections
                .map { section -> section.filterBlockedArtists(blockedArtistIds) }
                .filter { section -> section.items.isNotEmpty() || section.featuredCards.isNotEmpty() },
    )
}

fun BrowseResult.filterBlockedArtists(blockedArtistIds: Set<String>): BrowseResult {
    if (blockedArtistIds.isEmpty()) return this

    return copy(
        items =
            items.mapNotNull { section ->
                section.copy(
                    items =
                        section.items
                            .filterBlockedArtists(blockedArtistIds)
                            .ifEmpty { return@mapNotNull null },
                )
            },
    )
}
