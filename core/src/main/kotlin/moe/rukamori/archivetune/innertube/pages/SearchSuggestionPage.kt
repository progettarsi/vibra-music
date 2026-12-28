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
import moe.rukamori.archivetune.innertube.models.MusicResponsiveListItemRenderer
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.clean
import moe.rukamori.archivetune.innertube.models.extractArtists
import moe.rukamori.archivetune.innertube.models.oddElements
import moe.rukamori.archivetune.innertube.models.splitBySeparator

object SearchSuggestionPage {
    // Vibra: tolerant suggestion parser (no non-local return on optional album, optional album shuffle button, playlist support).
    fun fromMusicResponsiveListItemRenderer(renderer: MusicResponsiveListItemRenderer): YTItem? {
        val title =
            renderer.flexColumns
                .firstOrNull()
                ?.musicResponsiveListItemFlexColumnRenderer
                ?.text
                ?.runs
                ?.joinToString(separator = "") { it.text }
                ?.takeIf(String::isNotBlank)
                ?: return null
        val thumbnail = renderer.thumbnail?.getBestThumbnail()
        return when {
            renderer.isSong -> {
                val itemThumbnail = thumbnail ?: return null
                val watchEndpoint = renderer.resolvedWatchEndpoint
                val metadataGroups =
                    renderer.flexColumns
                        .drop(1)
                        .flatMap {
                            it.musicResponsiveListItemFlexColumnRenderer
                                ?.text
                                ?.runs
                                ?.splitBySeparator()
                                .orEmpty()
                        }.clean()
                SongItem(
                    id = renderer.playlistItemData?.videoId ?: watchEndpoint?.videoId ?: return null,
                    title = title,
                    artists = metadataGroups.extractArtists(),
                    album =
                        renderer.flexColumns
                            .getOrNull(2)
                            ?.musicResponsiveListItemFlexColumnRenderer
                            ?.text
                            ?.runs
                            ?.firstOrNull()
                            ?.let { run ->
                                run.navigationEndpoint?.browseEndpoint?.browseId?.let { browseId ->
                                    Album(
                                        name = run.text,
                                        id = browseId,
                                    )
                                }
                            },
                    duration = null,
                    thumbnail = itemThumbnail.normalizedUrl,
                    thumbnailWidth = itemThumbnail.width,
                    thumbnailHeight = itemThumbnail.height,
                    explicit =
                        renderer.badges?.find {
                            it.musicInlineBadgeRenderer?.icon?.iconType == "MUSIC_EXPLICIT_BADGE"
                        } != null,
                    endpoint = watchEndpoint,
                )
            }

            renderer.isArtist -> {
                ArtistItem(
                    id = renderer.navigationEndpoint?.browseEndpoint?.browseId ?: return null,
                    title = title,
                    thumbnail = thumbnail?.normalizedUrl,
                    thumbnailWidth = thumbnail?.width,
                    thumbnailHeight = thumbnail?.height,
                    shuffleEndpoint =
                        renderer.menu
                            ?.menuRenderer
                            ?.items
                            ?.find { it.menuNavigationItemRenderer?.icon?.iconType == "MUSIC_SHUFFLE" }
                            ?.menuNavigationItemRenderer
                            ?.navigationEndpoint
                            ?.watchPlaylistEndpoint,
                    radioEndpoint =
                        renderer.menu
                            ?.menuRenderer
                            ?.items
                            ?.find { it.menuNavigationItemRenderer?.icon?.iconType == "MIX" }
                            ?.menuNavigationItemRenderer
                            ?.navigationEndpoint
                            ?.watchPlaylistEndpoint,
                )
            }

            renderer.isAlbum -> {
                val itemThumbnail = thumbnail ?: return null
                val browseId = renderer.navigationEndpoint?.browseEndpoint?.browseId ?: return null
                val secondaryLine =
                    renderer.flexColumns
                        .getOrNull(1)
                        ?.musicResponsiveListItemFlexColumnRenderer
                        ?.text
                        ?.runs
                        ?.splitBySeparator()
                        .orEmpty()
                val playlistId =
                    renderer.resolvedWatchEndpoint?.playlistId
                        ?: renderer.menu
                            ?.menuRenderer
                            ?.items
                            ?.find {
                                it.menuNavigationItemRenderer?.icon?.iconType == "MUSIC_SHUFFLE"
                            }?.menuNavigationItemRenderer
                            ?.navigationEndpoint
                            ?.watchPlaylistEndpoint
                            ?.playlistId
                        ?: renderer.menu
                            ?.menuRenderer
                            ?.items
                            .orEmpty()
                            .firstNotNullOfOrNull { item ->
                                item.menuNavigationItemRenderer
                                    ?.navigationEndpoint
                                    ?.watchPlaylistEndpoint
                                    ?.playlistId
                            }
                        ?: browseId.removePrefix("MPREb_").let { "OLAK5uy_$it" }
                val artists =
                    secondaryLine
                        .extractArtists()
                        .takeIf { it.isNotEmpty() }
                        ?: secondaryLine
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
                AlbumItem(
                    browseId = browseId,
                    playlistId = playlistId,
                    title = title,
                    artists = artists,
                    year =
                        secondaryLine
                            .asReversed()
                            .asSequence()
                            .flatten()
                            .firstNotNullOfOrNull { run ->
                                run.text.trim().toIntOrNull()?.takeIf { it in 1900..2100 }
                            },
                    thumbnail = itemThumbnail.normalizedUrl,
                    thumbnailWidth = itemThumbnail.width,
                    thumbnailHeight = itemThumbnail.height,
                    explicit =
                        renderer.badges?.find {
                            it.musicInlineBadgeRenderer?.icon?.iconType == "MUSIC_EXPLICIT_BADGE"
                        } != null,
                )
            }

            renderer.isPlaylist -> {
                val id =
                    renderer.navigationEndpoint
                        ?.browseEndpoint
                        ?.browseId
                        ?.removePrefix("VL")
                        ?: renderer.resolvedWatchEndpoint?.playlistId?.removePrefix("VL")
                        ?: return null
                val secondaryLine =
                    renderer.flexColumns
                        .getOrNull(1)
                        ?.musicResponsiveListItemFlexColumnRenderer
                        ?.text
                        ?.runs
                        ?.splitBySeparator()
                        .orEmpty()
                val cleanedSecondary = secondaryLine.clean()
                val author =
                    cleanedSecondary
                        .firstOrNull()
                        ?.firstOrNull()
                        ?.let { run ->
                            run.text.trim().takeIf(String::isNotBlank)?.let { name ->
                                Artist(
                                    name = name,
                                    id = run.navigationEndpoint?.browseEndpoint?.browseId,
                                )
                            }
                        }
                PlaylistItem(
                    id = id,
                    title = title,
                    author = author,
                    songCountText =
                        secondaryLine
                            .lastOrNull()
                            ?.joinToString(separator = "") { it.text }
                            ?.trim()
                            ?.takeIf(String::isNotBlank),
                    thumbnail = thumbnail?.normalizedUrl,
                    thumbnailWidth = thumbnail?.width,
                    thumbnailHeight = thumbnail?.height,
                    playEndpoint = renderer.resolvedWatchEndpoint,
                    shuffleEndpoint =
                        renderer.menu
                            ?.menuRenderer
                            ?.items
                            ?.find { it.menuNavigationItemRenderer?.icon?.iconType == "MUSIC_SHUFFLE" }
                            ?.menuNavigationItemRenderer
                            ?.navigationEndpoint
                            ?.watchPlaylistEndpoint,
                    radioEndpoint =
                        renderer.menu
                            ?.menuRenderer
                            ?.items
                            ?.find { it.menuNavigationItemRenderer?.icon?.iconType == "MIX" }
                            ?.menuNavigationItemRenderer
                            ?.navigationEndpoint
                            ?.watchPlaylistEndpoint,
                )
            }

            else -> {
                null
            }
        }
    }
}
