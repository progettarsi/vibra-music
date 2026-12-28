/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.innertube.pages

import moe.rukamori.archivetune.innertube.models.Album
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.AlbumReleaseType
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.MusicCarouselShelfRenderer
import moe.rukamori.archivetune.innertube.models.MusicCardShelfRenderer
import moe.rukamori.archivetune.innertube.models.MusicMultiRowListItemRenderer
import moe.rukamori.archivetune.innertube.models.MusicShelfRenderer
import moe.rukamori.archivetune.innertube.models.MusicTwoRowItemRenderer
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PODCAST_SHOW_BROWSE_PREFIX
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SectionListRenderer
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.oddElements
import moe.rukamori.archivetune.innertube.models.toArtists
import moe.rukamori.archivetune.innertube.utils.parseTime

data class HomePage(
    val chips: List<Chip>?,
    val sections: List<Section>,
    val continuation: String? = null,
    val isAnonymousFallback: Boolean = false,
) {
    data class Chip(
        val title: String,
        val endpoint: BrowseEndpoint?,
        val deselectEndPoint: BrowseEndpoint?,
    ) {
        companion object {
            fun fromChipCloudChipRenderer(renderer: SectionListRenderer.Header.ChipCloudRenderer.Chip): Chip? {
                return Chip(
                    title =
                        renderer.chipCloudChipRenderer.text
                            ?.runs
                            ?.firstOrNull()
                            ?.text ?: return null,
                    endpoint = renderer.chipCloudChipRenderer.navigationEndpoint.browseEndpoint,
                    deselectEndPoint = renderer.chipCloudChipRenderer.onDeselectedCommand?.browseEndpoint,
                )
            }
        }
    }

    data class Section(
        val title: String,
        val label: String?,
        val thumbnail: String?,
        val endpoint: BrowseEndpoint?,
        val items: List<YTItem>,
        val numItemsPerColumn: Int? = null,
        val playEndpoint: WatchEndpoint? = null,
        val featuredCards: List<FeaturedCard> = emptyList(),
    ) {
        data class FeaturedCard(
            val id: String,
            val title: String,
            val subtitle: String?,
            val thumbnail: String?,
            val endpoint: BrowseEndpoint?,
            val playEndpoint: WatchEndpoint?,
            val shuffleEndpoint: WatchEndpoint?,
            val radioEndpoint: WatchEndpoint?,
            val itemIds: List<String>,
        )

        companion object {
            fun fromMusicCarouselShelfRenderer(renderer: MusicCarouselShelfRenderer): Section? {
                val featuredCards =
                    renderer.contents.mapNotNull { content ->
                        content.musicCardShelfRenderer?.toFeaturedCard()
                    }.distinctBy { featuredCard -> featuredCard.card.id }
                val items =
                    renderer.contents
                        .mapNotNull { content ->
                            content.musicTwoRowItemRenderer?.let { fromMusicTwoRowItemRenderer(it) }
                                ?: content.musicResponsiveListItemRenderer?.let { SearchPage.toYTItem(it) }
                                ?: content.musicMultiRowListItemRenderer?.let { fromMusicMultiRowListItemRenderer(it) }
                        } + featuredCards.flatMap { card -> card.items }
                if (items.isEmpty()) return null

                return Section(
                    title =
                        renderer.header
                            ?.musicCarouselShelfBasicHeaderRenderer
                            ?.title
                            ?.runs
                            ?.firstOrNull()
                            ?.text ?: return null,
                    label =
                        renderer.header.musicCarouselShelfBasicHeaderRenderer.strapline
                            ?.runs
                            ?.firstOrNull()
                            ?.text,
                    thumbnail =
                        renderer.header.musicCarouselShelfBasicHeaderRenderer.thumbnail
                            ?.musicThumbnailRenderer
                            ?.getThumbnailUrl(),
                    endpoint =
                        renderer.header.musicCarouselShelfBasicHeaderRenderer.moreContentButton
                            ?.buttonRenderer
                            ?.navigationEndpoint
                            ?.browseEndpoint,
                    items = items,
                    numItemsPerColumn = renderer.numItemsPerColumn,
                    playEndpoint =
                        renderer.header.musicCarouselShelfBasicHeaderRenderer.moreContentButton
                            ?.buttonRenderer
                            ?.let { button ->
                                button.command?.anyWatchEndpoint ?: button.navigationEndpoint?.anyWatchEndpoint
                            }
                            ?.takeIf { endpoint -> !endpoint.playlistId.isNullOrBlank() },
                    featuredCards = featuredCards.map { featuredCard -> featuredCard.card },
                )
            }

            fun fromMusicShelfRenderer(renderer: MusicShelfRenderer): Section? {
                val title = renderer.title?.runs?.firstOrNull()?.text ?: return null
                val items =
                    renderer.contents.orEmpty().mapNotNull { content ->
                        content.musicResponsiveListItemRenderer?.let { SearchPage.toYTItem(it) }
                            ?: content.musicMultiRowListItemRenderer?.let { fromMusicMultiRowListItemRenderer(it) }
                    }
                if (items.isEmpty()) return null

                return Section(
                    title = title,
                    label = null,
                    thumbnail = null,
                    endpoint =
                        renderer.moreContentButton
                            ?.buttonRenderer
                            ?.navigationEndpoint
                            ?.browseEndpoint,
                    items = items,
                    playEndpoint =
                        renderer.moreContentButton
                            ?.buttonRenderer
                            ?.let { button ->
                                button.command?.anyWatchEndpoint ?: button.navigationEndpoint?.anyWatchEndpoint
                            }
                            ?.takeIf { endpoint -> !endpoint.playlistId.isNullOrBlank() },
                )
            }

            fun fromMusicCardShelfRenderer(renderer: MusicCardShelfRenderer): Section? {
                val featuredCard = renderer.toFeaturedCard() ?: return null

                val title =
                    renderer.header
                        ?.musicCardShelfHeaderBasicRenderer
                        ?.title
                        ?.runs
                        ?.joinToString(separator = "") { it.text }
                        ?.takeIf(String::isNotBlank)
                        ?: renderer.title?.runs
                            ?.joinToString(separator = "") { it.text }
                            ?.takeIf(String::isNotBlank)
                        ?: return null

                return Section(
                    title = title,
                    label = null,
                    thumbnail = null,
                    endpoint = null,
                    items = featuredCard.items,
                    featuredCards = listOf(featuredCard.card),
                )
            }

            private fun MusicCardShelfRenderer.toFeaturedCard(): ParsedFeaturedCard? {
                val items =
                    contents.orEmpty().mapNotNull { content ->
                        content.musicResponsiveListItemRenderer
                            ?.let { SearchPage.toYTItem(it) }
                            ?.let { it as? SongItem }
                    }
                if (items.isEmpty()) return null

                val title =
                    title?.runs
                        ?.joinToString(separator = "") { it.text }
                        ?.takeIf(String::isNotBlank)
                        ?: return null
                val endpoint =
                    onTap?.browseEndpoint
                        ?.takeIf { browseEndpoint ->
                            browseEndpoint.isPlaylistEndpoint || browseEndpoint.browseId.startsWith("VL")
                        } ?: return null
                val buttonEndpoints =
                    buttons.mapNotNull { button ->
                        val br = button.buttonRenderer ?: return@mapNotNull null
                        br.icon?.iconType to
                            (br.command?.anyWatchEndpoint
                                ?: br.navigationEndpoint?.anyWatchEndpoint)
                    }.toMap()
                val playEndpoint = buttonEndpoints["PLAY_ARROW"]
                val shuffleEndpoint = buttonEndpoints["MUSIC_SHUFFLE"]
                val radioEndpoint = buttonEndpoints["MIX"]
                val id = endpoint.browseId.removePrefix("VL").takeIf(String::isNotBlank) ?: return null

                return ParsedFeaturedCard(
                    card =
                        FeaturedCard(
                            id = id,
                            title = title,
                            subtitle = sanitizeSubtitleRuns(subtitle?.runs),
                            thumbnail = thumbnail?.getBestThumbnail()?.normalizedUrl,
                            endpoint = endpoint,
                            playEndpoint = playEndpoint,
                            shuffleEndpoint = shuffleEndpoint,
                            radioEndpoint = radioEndpoint,
                            itemIds = items.map(SongItem::id),
                        ),
                    items = items,
                )
            }

            private fun fromMusicTwoRowItemRenderer(renderer: MusicTwoRowItemRenderer): YTItem? {
                return when {
                    renderer.isEpisode -> {
                        val endpoint = renderer.watchEndpoint ?: return null
                        val thumbnail = renderer.thumbnailRenderer.musicThumbnailRenderer?.getBestThumbnail() ?: return null
                        val subtitleRuns = renderer.subtitle?.runs.orEmpty()
                        val podcast = subtitleRuns.toPodcastArtist()
                        val durationText = subtitleRuns.asReversed().firstNotNullOfOrNull { it.text.takeIf { text -> text.parseTime() != null } }
                        EpisodeItem(
                            id = endpoint.videoId ?: return null,
                            browseId =
                                renderer.title.runs
                                    ?.firstNotNullOfOrNull { it.navigationEndpoint?.browseEndpoint }
                                    ?.takeIf { it.isPodcastEpisodeEndpoint }
                                    ?.browseId,
                            title = renderer.title.runs?.joinToString(separator = "") { it.text }?.takeIf(String::isNotBlank) ?: return null,
                            podcast = podcast,
                            description = null,
                            dateText = subtitleRuns.episodeDateText(podcast?.name),
                            durationText = durationText,
                            duration = durationText?.parseTime(),
                            thumbnail = thumbnail.normalizedUrl,
                            endpoint = endpoint,
                            thumbnailWidth = thumbnail.width,
                            thumbnailHeight = thumbnail.height,
                        )
                    }

                    renderer.isPodcast -> {
                        val endpoint = renderer.navigationEndpoint.browseEndpoint ?: return null
                        val thumbnail = renderer.thumbnailRenderer.musicThumbnailRenderer?.getBestThumbnail()
                        PodcastItem(
                            browseId = endpoint.browseId,
                            playlistId =
                                renderer.watchEndpoint?.playlistId
                                    ?: endpoint.browseId.removePrefix(PODCAST_SHOW_BROWSE_PREFIX).takeIf(String::isNotBlank),
                            title = renderer.title.runs?.joinToString(separator = "") { it.text }?.takeIf(String::isNotBlank) ?: return null,
                            author = renderer.subtitle?.runs.orEmpty().toPodcastAuthor(),
                            thumbnail = thumbnail?.normalizedUrl,
                            thumbnailWidth = thumbnail?.width,
                            thumbnailHeight = thumbnail?.height,
                        )
                    }

                    renderer.isSong -> {
                        val subtitleRuns = renderer.subtitle?.runs ?: return null
                        val artists = subtitleRuns.toArtists()
                        val thumbnail = renderer.thumbnailRenderer.musicThumbnailRenderer?.getBestThumbnail() ?: return null
                        val endpoint =
                            renderer.navigationEndpoint.anyWatchEndpoint
                                ?: renderer.thumbnailOverlay
                                    ?.musicItemThumbnailOverlayRenderer
                                    ?.content
                                    ?.musicPlayButtonRenderer
                                    ?.playNavigationEndpoint
                                    ?.anyWatchEndpoint
                        SongItem(
                            id = endpoint?.videoId ?: return null,
                            title =
                                renderer.title.runs
                                    ?.firstOrNull()
                                    ?.text ?: return null,
                            artists = artists,
                            album =
                                subtitleRuns
                                    .firstOrNull { run ->
                                        run.navigationEndpoint
                                            ?.browseEndpoint
                                            ?.browseId
                                            ?.startsWith("MPREb_") == true
                                    }?.let { run ->
                                        val endpoint = run.navigationEndpoint?.browseEndpoint ?: return null
                                        Album(
                                            name = run.text,
                                            id = endpoint.browseId,
                                        )
                                    },
                            duration = null,
                            thumbnail = thumbnail.normalizedUrl,
                            thumbnailWidth = thumbnail.width,
                            thumbnailHeight = thumbnail.height,
                            explicit =
                                renderer.subtitleBadges?.any {
                                    it.musicInlineBadgeRenderer?.icon?.iconType == "MUSIC_EXPLICIT_BADGE"
                                } == true,
                            endpoint = endpoint,
                        )
                    }

                    renderer.isAlbum -> {
                        val thumbnail = renderer.thumbnailRenderer.musicThumbnailRenderer?.getBestThumbnail() ?: return null
                        val parsedAlbumMeta = parseAlbumSubtitleRuns(renderer.subtitle?.runs)
                        AlbumItem(
                            browseId = renderer.navigationEndpoint.browseEndpoint?.browseId ?: return null,
                            playlistId =
                                renderer.thumbnailOverlay
                                    ?.musicItemThumbnailOverlayRenderer
                                    ?.content
                                    ?.musicPlayButtonRenderer
                                    ?.playNavigationEndpoint
                                    ?.watchPlaylistEndpoint
                                    ?.playlistId ?: return null,
                            title =
                                renderer.title.runs
                                    ?.firstOrNull()
                                    ?.text ?: return null,
                            artists = parsedAlbumMeta.artists,
                            year = parsedAlbumMeta.year,
                            thumbnail = thumbnail.normalizedUrl,
                            thumbnailWidth = thumbnail.width,
                            thumbnailHeight = thumbnail.height,
                            releaseType = parsedAlbumMeta.releaseType,
                            explicit =
                                renderer.subtitleBadges?.find {
                                    it.musicInlineBadgeRenderer?.icon?.iconType == "MUSIC_EXPLICIT_BADGE"
                                } != null,
                        )
                    }

                    renderer.isPlaylist -> {
                        val thumbnail = renderer.thumbnailRenderer.musicThumbnailRenderer?.getBestThumbnail() ?: return null
                        val parsedPlaylistMeta = parsePlaylistSubtitleRuns(renderer.subtitle?.runs)
                        PlaylistItem(
                            id =
                                renderer.navigationEndpoint.browseEndpoint
                                    ?.browseId
                                    ?.removePrefix("VL") ?: return null,
                            title =
                                renderer.title.runs
                                    ?.firstOrNull()
                                    ?.text ?: return null,
                            author = parsedPlaylistMeta.author,
                            songCountText = parsedPlaylistMeta.songCountText,
                            thumbnail = thumbnail.normalizedUrl,
                            thumbnailWidth = thumbnail.width,
                            thumbnailHeight = thumbnail.height,
                            playEndpoint =
                                renderer.thumbnailOverlay
                                    ?.musicItemThumbnailOverlayRenderer
                                    ?.content
                                    ?.musicPlayButtonRenderer
                                    ?.playNavigationEndpoint
                                    ?.watchPlaylistEndpoint ?: return null,
                            shuffleEndpoint =
                                renderer.menu
                                    ?.menuRenderer
                                    ?.items
                                    ?.find {
                                        it.menuNavigationItemRenderer?.icon?.iconType == "MUSIC_SHUFFLE"
                                    }?.menuNavigationItemRenderer
                                    ?.navigationEndpoint
                                    ?.watchPlaylistEndpoint ?: return null,
                            radioEndpoint =
                                renderer.menu.menuRenderer.items
                                    .find {
                                        it.menuNavigationItemRenderer?.icon?.iconType == "MIX"
                                    }?.menuNavigationItemRenderer
                                    ?.navigationEndpoint
                                    ?.watchPlaylistEndpoint,
                        )
                    }

                    renderer.isArtist -> {
                        val thumbnail = renderer.thumbnailRenderer.musicThumbnailRenderer?.getBestThumbnail() ?: return null
                        ArtistItem(
                            id = renderer.navigationEndpoint.browseEndpoint?.browseId ?: return null,
                            title =
                                renderer.title.runs
                                    ?.lastOrNull()
                                    ?.text ?: return null,
                            thumbnail = thumbnail.normalizedUrl,
                            thumbnailWidth = thumbnail.width,
                            thumbnailHeight = thumbnail.height,
                            shuffleEndpoint =
                                renderer.menu
                                    ?.menuRenderer
                                    ?.items
                                    ?.find {
                                        it.menuNavigationItemRenderer?.icon?.iconType == "MUSIC_SHUFFLE"
                                    }?.menuNavigationItemRenderer
                                    ?.navigationEndpoint
                                    ?.watchPlaylistEndpoint ?: return null,
                            radioEndpoint =
                                renderer.menu.menuRenderer.items
                                    .find {
                                        it.menuNavigationItemRenderer?.icon?.iconType == "MIX"
                                    }?.menuNavigationItemRenderer
                                    ?.navigationEndpoint
                                    ?.watchPlaylistEndpoint ?: return null,
                        )
                    }

                    else -> {
                        null
                    }
                }
            }

            private fun fromMusicMultiRowListItemRenderer(renderer: MusicMultiRowListItemRenderer): YTItem? {
                val episode = renderer.toEpisodeItem()
                if (episode != null && (episode.endpoint.isPodcastEpisodeEndpoint || episode.browseId != null)) {
                    return episode
                }

                val endpoint =
                    renderer.onTap?.anyWatchEndpoint
                        ?: renderer.overlay
                            ?.musicItemThumbnailOverlayRenderer
                            ?.content
                            ?.musicPlayButtonRenderer
                            ?.playNavigationEndpoint
                            ?.anyWatchEndpoint
                val thumbnail = renderer.thumbnail?.musicThumbnailRenderer?.getBestThumbnail()
                val title = renderer.title?.runs?.joinToString(separator = "") { it.text }
                if (endpoint == null || thumbnail == null || title.isNullOrBlank()) return null

                return SongItem(
                    id = endpoint.videoId ?: return null,
                    title = title,
                    artists = renderer.subtitle?.runs?.toArtists().orEmpty(),
                    album = null,
                    duration = null,
                    thumbnail = thumbnail.normalizedUrl,
                    thumbnailWidth = thumbnail.width,
                    thumbnailHeight = thumbnail.height,
                    explicit = false,
                    endpoint = endpoint,
                )
            }

            private fun List<moe.rukamori.archivetune.innertube.models.Run>.toPodcastArtist(): Artist? {
                val show = firstOrNull { it.navigationEndpoint?.browseEndpoint?.isPodcastShowEndpoint == true }
                if (show != null) return Artist(name = show.text, id = show.navigationEndpoint?.browseEndpoint?.browseId)
                val linked =
                    firstNotNullOfOrNull { run ->
                        run.navigationEndpoint
                            ?.browseEndpoint
                            ?.takeIf { it.isPodcastShowEndpoint || it.isArtistEndpoint || it.browseId.startsWith("UC") }
                            ?.let { Artist(name = run.text, id = it.browseId) }
                    }
                if (linked != null) return linked
                return filter { run ->
                    val text = run.text.trim()
                    run.isPodcastMetadataText() &&
                        text.any(Char::isLetter) &&
                        text.parseTime() == null &&
                        !text.equals("Episode", ignoreCase = true) &&
                        !text.equals("Podcast", ignoreCase = true) &&
                        !text.equals("Episodio", ignoreCase = true)
                }.lastOrNull()?.let { run -> Artist(name = run.text.trim(), id = null) }
            }

            private fun List<moe.rukamori.archivetune.innertube.models.Run>.toPodcastAuthor(): Artist? =
                toPodcastArtist()
                    ?: firstOrNull { run -> run.isPodcastMetadataText() && run.text.parseTime() == null }
                        ?.let { run -> Artist(name = run.text.trim(), id = run.navigationEndpoint?.browseEndpoint?.browseId) }

            private fun List<moe.rukamori.archivetune.innertube.models.Run>.episodeDateText(podcastName: String?): String? =
                firstOrNull { run ->
                    run.isPodcastMetadataText() &&
                        run.text.parseTime() == null &&
                        run.text.trim() != podcastName
                }?.text?.trim()

            private fun moe.rukamori.archivetune.innertube.models.Run.isPodcastMetadataText(): Boolean {
                val normalizedText = text.trim()
                return normalizedText.isNotBlank() && normalizedText.any(Char::isLetterOrDigit)
            }

            private data class ParsedFeaturedCard(
                val card: FeaturedCard,
                val items: List<SongItem>,
            )

            internal data class ParsedAlbumSubtitle(
                val artists: List<Artist>?,
                val year: Int?,
                val releaseType: AlbumReleaseType,
            )

            internal data class ParsedPlaylistSubtitle(
                val author: Artist?,
                val songCountText: String?,
            )

            internal fun parseAlbumSubtitleRuns(
                runs: List<moe.rukamori.archivetune.innertube.models.Run>?,
            ): ParsedAlbumSubtitle {
                val contentRuns = runs.orEmpty().filterNot { isSeparatorToken(it.text) }
                if (contentRuns.isEmpty()) {
                    return ParsedAlbumSubtitle(artists = null, year = null, releaseType = AlbumReleaseType.ALBUM)
                }
                var releaseType = AlbumReleaseType.ALBUM
                var year: Int? = null
                val artists = mutableListOf<Artist>()
                for (run in contentRuns) {
                    val trimmed = run.text.trim()
                    val parsedType = parseAlbumReleaseTypeToken(trimmed)
                    val parsedYear = trimmed.toIntOrNull()?.takeIf { it in 1900..2100 }
                    when {
                        parsedType != null && run.navigationEndpoint == null -> releaseType = parsedType
                        parsedYear != null && year == null && run.navigationEndpoint == null -> year = parsedYear
                        isRawYouTubeMetricToken(trimmed) -> Unit
                        else ->
                            artists +=
                                Artist(
                                    name = trimmed,
                                    id = run.navigationEndpoint?.browseEndpoint?.browseId,
                                )
                    }
                }
                return ParsedAlbumSubtitle(
                    artists = artists.takeIf { it.isNotEmpty() },
                    year = year,
                    releaseType = releaseType,
                )
            }

            internal fun parsePlaylistSubtitleRuns(
                runs: List<moe.rukamori.archivetune.innertube.models.Run>?,
            ): ParsedPlaylistSubtitle {
                val contentRuns = runs.orEmpty().filterNot { isSeparatorToken(it.text) }
                if (contentRuns.isEmpty()) {
                    return ParsedPlaylistSubtitle(author = null, songCountText = null)
                }
                val songCountText = contentRuns.firstOrNull { isTrackCountToken(it.text.trim()) }?.text?.trim()
                val authorRun =
                    contentRuns.firstOrNull { run ->
                        val browse = run.navigationEndpoint?.browseEndpoint
                        browse != null && (browse.isArtistEndpoint || browse.browseId.startsWith("UC"))
                    }
                        ?: contentRuns.firstOrNull { run ->
                            val trimmed = run.text.trim()
                            !isRawYouTubeMetricToken(trimmed) &&
                                !isTrackCountToken(trimmed) &&
                                !isGenericPlaylistLabel(trimmed)
                        }
                return ParsedPlaylistSubtitle(
                    author =
                        authorRun?.let {
                            Artist(
                                name = it.text.trim(),
                                id = it.navigationEndpoint?.browseEndpoint?.browseId,
                            )
                        },
                    songCountText = songCountText,
                )
            }

            fun sanitizeSubtitleRuns(runs: List<moe.rukamori.archivetune.innertube.models.Run>?): String? {
                val cleaned =
                    runs
                        .orEmpty()
                        .map { it.text.trim() }
                        .filterNot { token ->
                            isSeparatorToken(token) ||
                                isRawYouTubeMetricToken(token) ||
                                isGenericPlaylistLabel(token)
                        }
                return cleaned.takeIf { it.isNotEmpty() }?.joinToString(separator = " · ")
            }

            fun sanitizeSubtitleText(raw: String?): String? {
                if (raw.isNullOrBlank()) return null
                val parts =
                    raw
                        .split('•', '·')
                        .map { it.trim() }
                        .filter { token ->
                            token.isNotBlank() &&
                                !isSeparatorToken(token) &&
                                !isRawYouTubeMetricToken(token) &&
                                !isGenericPlaylistLabel(token)
                        }
                return parts.takeIf { it.isNotEmpty() }?.joinToString(separator = " · ")
            }

            fun isRawYouTubeMetricToken(text: String): Boolean =
                RAW_METRIC_REGEX.matches(text.trim())

            private fun isTrackCountToken(text: String): Boolean =
                TRACK_COUNT_REGEX.matches(text.trim())

            private fun isSeparatorToken(text: String): Boolean {
                val trimmed = text.trim()
                return trimmed.isEmpty() || trimmed.none(Char::isLetterOrDigit)
            }

            private fun isGenericPlaylistLabel(text: String): Boolean =
                text.trim().lowercase(java.util.Locale.ROOT) in GENERIC_PLAYLIST_LABELS

            private fun parseAlbumReleaseTypeToken(text: String): AlbumReleaseType? =
                when (text.trim().lowercase(java.util.Locale.ROOT)) {
                    "album" -> AlbumReleaseType.ALBUM
                    "single", "singles", "singolo", "singoli" -> AlbumReleaseType.SINGLE
                    "ep", "eps" -> AlbumReleaseType.EP
                    else -> null
                }

            private val RAW_METRIC_REGEX =
                Regex(
                    """^[\d.,]+\s*(?:[kmb]|mila|mln|mld|mil|mio|mrd)?\s*(?:di\s+)?(?:views?|plays?|visualizzazioni?|riproduzioni?|ascolti?|subscribers?|iscritti|listeners?|ascoltatori|monthly\s+listeners?|ascoltatori\s+mensili)$""",
                    RegexOption.IGNORE_CASE,
                )

            private val TRACK_COUNT_REGEX =
                Regex(
                    """^[\d.,]+\+?\s*(?:songs?|tracks?|brani?|brano|titoli?|videos?|episod(?:es?|i))$""",
                    RegexOption.IGNORE_CASE,
                )

            private val GENERIC_PLAYLIST_LABELS = setOf("playlist", "playlists")
        }
    }

    fun filterExplicit(enabled: Boolean = true) =
        if (enabled) {
            copy(
                sections =
                    sections.map {
                        it.copy(items = it.items.filterExplicit())
                    },
            )
        } else {
            this
        }
}
