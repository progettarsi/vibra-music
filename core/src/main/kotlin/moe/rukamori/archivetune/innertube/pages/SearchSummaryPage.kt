/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.innertube.pages

import moe.rukamori.archivetune.innertube.models.Album
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.MusicCardShelfRenderer
import moe.rukamori.archivetune.innertube.models.MusicResponsiveListItemRenderer
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.extractArtists
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.innertube.models.oddElements
import moe.rukamori.archivetune.innertube.models.splitBySeparator
import moe.rukamori.archivetune.innertube.utils.parseTime

data class SearchSummary(
    val title: String,
    val items: List<YTItem>,
)

data class SearchSummaryPage(
    val summaries: List<SearchSummary>,
) {
    fun filterExplicit(enabled: Boolean) =
        if (enabled) {
            SearchSummaryPage(
                summaries.mapNotNull { s ->
                    SearchSummary(
                        title = s.title,
                        items =
                            s.items.filterExplicit().ifEmpty {
                                return@mapNotNull null
                            },
                    )
                },
            )
        } else {
            this
        }

    fun filterVideo(enabled: Boolean) =
        if (enabled) {
            SearchSummaryPage(
                summaries.mapNotNull { s ->
                    val filtered = s.items.filterVideo()
                    // Vibra: never eliminate the sole primary Top Result via filterVideo.
                    val preserved =
                        if (s.title.equals("Top results", ignoreCase = true) && s.items.isNotEmpty()) {
                            val primaryTop = s.items.first()
                            if (filtered.none { it::class == primaryTop::class && it.id == primaryTop.id }) {
                                listOf(primaryTop) + filtered
                            } else {
                                filtered
                            }
                        } else {
                            filtered
                        }
                    SearchSummary(
                        title = s.title,
                        items = preserved.ifEmpty { return@mapNotNull null },
                    )
                },
            )
        } else {
            this
        }

    companion object {
        private fun MusicCardShelfRenderer.buttonWatchEndpoint(iconType: String) =
            buttons
                .firstNotNullOfOrNull { button ->
                    val br = button.buttonRenderer ?: return@firstNotNullOfOrNull null
                    if (br.icon?.iconType != iconType) return@firstNotNullOfOrNull null
                    br.command?.watchPlaylistEndpoint
                        ?: br.navigationEndpoint?.watchPlaylistEndpoint
                        ?: br.command?.anyWatchEndpoint
                        ?: br.navigationEndpoint?.anyWatchEndpoint
                }

        fun itemsFromMusicCardShelfRenderer(renderer: MusicCardShelfRenderer): List<YTItem> {
            val artist =
                renderer.onTap?.browseEndpoint
                    ?.takeIf { it.isArtistEndpoint || it.isUserChannelEndpoint }
                    ?.let { endpoint ->
                        renderer.title?.runs
                            ?.joinToString(separator = "") { it.text }
                            ?.takeIf(String::isNotBlank)
                            ?.let { Artist(name = it, id = endpoint.browseId) }
                    }
            return buildList {
                fromMusicCardShelfRenderer(renderer)?.let { add(it) }
                renderer.contents.orEmpty().forEach { content ->
                    val item =
                        content.musicResponsiveListItemRenderer
                            ?.let { fromMusicResponsiveListItemRenderer(it) }
                            ?: return@forEach
                    add(
                        if (item is SongItem && item.artists.isEmpty() && artist != null) {
                            item.copy(artists = listOf(artist))
                        } else {
                            item
                        },
                    )
                }
            }
        }

        // Vibra: tolerant Top Result parser (full title runs, animated thumbnail fallback, optional action buttons, command/navigationEndpoint).
        fun fromMusicCardShelfRenderer(renderer: MusicCardShelfRenderer): YTItem? {
            val titleText =
                renderer.title?.runs
                    ?.joinToString(separator = "") { it.text }
                    ?.takeIf(String::isNotBlank)
            val subtitle = renderer.subtitle?.runs?.splitBySeparator().orEmpty()
            val thumbnail = renderer.thumbnail?.getBestThumbnail()
            val onTap = renderer.onTap
            return when {
                onTap?.watchEndpoint != null -> {
                    val itemThumbnail = thumbnail ?: return null
                    val albumRun =
                        subtitle
                            .asSequence()
                            .flatten()
                            .firstOrNull { it.navigationEndpoint?.browseEndpoint?.isAlbumEndpoint == true }
                            ?: subtitle
                                .getOrNull(2)
                                ?.firstOrNull()
                                ?.takeIf { it.navigationEndpoint?.browseEndpoint != null }
                    SongItem(
                        id = onTap.watchEndpoint.videoId ?: return null,
                        title = titleText ?: return null,
                        artists = subtitle.extractArtists(),
                        album =
                            albumRun?.navigationEndpoint?.browseEndpoint?.browseId?.let { albumId ->
                                Album(
                                    name = albumRun.text,
                                    id = albumId,
                                )
                            },
                        duration =
                            subtitle
                                .asReversed()
                                .asSequence()
                                .flatten()
                                .firstNotNullOfOrNull { it.text.parseTime() },
                        thumbnail = itemThumbnail.normalizedUrl,
                        thumbnailWidth = itemThumbnail.width,
                        thumbnailHeight = itemThumbnail.height,
                        explicit =
                            renderer.subtitleBadges?.find {
                                it.musicInlineBadgeRenderer?.icon?.iconType == "MUSIC_EXPLICIT_BADGE"
                            } != null,
                        endpoint = onTap.watchEndpoint,
                    )
                }

                onTap?.browseEndpoint?.let { it.isArtistEndpoint || it.isUserChannelEndpoint } == true -> {
                    val browseEndpoint = onTap.browseEndpoint
                    ArtistItem(
                        id = browseEndpoint.browseId,
                        title = titleText ?: return null,
                        thumbnail = thumbnail?.normalizedUrl,
                        thumbnailWidth = thumbnail?.width,
                        thumbnailHeight = thumbnail?.height,
                        shuffleEndpoint = renderer.buttonWatchEndpoint("MUSIC_SHUFFLE"),
                        radioEndpoint = renderer.buttonWatchEndpoint("MIX"),
                    )
                }

                onTap?.browseEndpoint?.isAlbumEndpoint == true -> {
                    val itemThumbnail = thumbnail ?: return null
                    val browseId = onTap.browseEndpoint.browseId
                    val playlistId =
                        renderer.buttons
                            .firstNotNullOfOrNull { button ->
                                val br = button.buttonRenderer ?: return@firstNotNullOfOrNull null
                                br.command?.anyWatchEndpoint?.playlistId
                                    ?: br.navigationEndpoint?.anyWatchEndpoint?.playlistId
                            }
                            ?: browseId.removePrefix("MPREb_").let { "OLAK5uy_$it" }
                    val artists =
                        subtitle
                            .extractArtists()
                            .takeIf { it.isNotEmpty() }
                            ?: subtitle
                                .getOrNull(1)
                                ?.oddElements()
                                ?.mapNotNull { run ->
                                    run.text.trim().takeIf(String::isNotBlank)?.let { name ->
                                        Artist(
                                            name = name,
                                            id = run.navigationEndpoint?.browseEndpoint?.browseId,
                                        )
                                    }
                                }?.takeIf { it.isNotEmpty() }
                    val year =
                        subtitle
                            .asReversed()
                            .asSequence()
                            .flatten()
                            .firstNotNullOfOrNull { run ->
                                run.text.trim().toIntOrNull()?.takeIf { it in 1900..2100 }
                            }
                    AlbumItem(
                        browseId = browseId,
                        playlistId = playlistId,
                        title = titleText ?: return null,
                        artists = artists,
                        year = year,
                        thumbnail = itemThumbnail.normalizedUrl,
                        thumbnailWidth = itemThumbnail.width,
                        thumbnailHeight = itemThumbnail.height,
                        explicit =
                            renderer.subtitleBadges?.find {
                                it.musicInlineBadgeRenderer?.icon?.iconType == "MUSIC_EXPLICIT_BADGE"
                            } != null,
                    )
                }

                onTap?.browseEndpoint?.isPlaylistEndpoint == true -> {
                    val authorText =
                        subtitle
                            .dropWhile { group ->
                                val joined = group.joinToString(separator = "") { it.text }.trim()
                                joined.equals("Playlist", ignoreCase = true) ||
                                    joined.equals("Community playlist", ignoreCase = true) ||
                                    joined.equals("Featured playlist", ignoreCase = true)
                            }.firstOrNull()
                            ?.joinToString(separator = "") { it.text }
                            ?.trim()
                            ?.takeIf(String::isNotBlank)
                            ?: renderer.subtitle?.runs?.joinToString(separator = "") { it.text }?.trim()?.takeIf(String::isNotBlank)
                    PlaylistItem(
                        id =
                            onTap.browseEndpoint.browseId
                                .removePrefix("VL"),
                        title = titleText ?: return null,
                        author =
                            authorText?.let {
                                Artist(
                                    id = null,
                                    name = it,
                                )
                            },
                        songCountText = null,
                        thumbnail = thumbnail?.normalizedUrl,
                        thumbnailWidth = thumbnail?.width,
                        thumbnailHeight = thumbnail?.height,
                        playEndpoint = renderer.buttonWatchEndpoint("PLAY_ARROW"),
                        shuffleEndpoint = renderer.buttonWatchEndpoint("MUSIC_SHUFFLE"),
                        radioEndpoint = renderer.buttonWatchEndpoint("MIX"),
                    )
                }

                else -> {
                    null
                }
            }
        }

        fun fromMusicResponsiveListItemRenderer(renderer: MusicResponsiveListItemRenderer): YTItem? = SearchPage.toYTItem(renderer)
    }
}
