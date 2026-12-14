/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.mood

import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.home.HomeCardModel
import app.vibra.ui.home.HomeItemCategory
import app.vibra.ui.home.HomeItemTarget
import app.vibra.ui.home.HomeLayoutComposer
import app.vibra.ui.home.ImmutableItems
import app.vibra.ui.home.toImmutableItems
import java.text.Normalizer
import java.util.Locale
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_UGC
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.BrowseResult
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.innertube.pages.MoodAndGenres
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage

/**
 * Pure, deterministic InnerTube Mood chip matcher, clean-audio filter, and section mapper.
 * Runs off the main thread and is 100% JVM unit-testable.
 */
object MoodContentParser {
    private const val MAX_QUICK_PICKS = 5
    private const val FEATURED_PLAYLISTS_COUNT = 3
    private const val MAX_MORE_PLAYLISTS = 14
    private const val MAX_ALBUMS = 14
    private const val MAX_ARTISTS = 6
    private const val WIDESCREEN_ASPECT_THRESHOLD = 1.25f

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NON_ALNUM_SPACE_REGEX = Regex("[^\\p{L}\\p{N}\\s]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    private val VIDEO_OR_LIVE_SECTION_KEYWORDS =
        listOf(
            "music video",
            "music videos",
            "video musicali",
            "videoclip",
            "live performance",
            "live performances",
            "esibizioni dal vivo",
            "concert",
            "concerti",
            "podcast",
            "podcasts",
            "episode",
            "episodi",
        )

    private val VIDEO_OR_LIVE_TITLE_MARKERS =
        listOf(
            "official video",
            "official music video",
            "official visualizer",
            "lyric video",
            "music video",
            "(live",
            "[live",
            "live at ",
            "live from ",
            "live session",
            "live performance",
            "concert film",
            "tiny desk",
            "vevo live",
            "acustico live",
        )

    private val QUICK_PICK_SECTION_KEYWORDS =
        listOf(
            "quick pick",
            "scelte rapide",
            "start radio",
            "avvia radio",
            "songs",
            "brani",
            "listen again",
            "riascolta",
            "picks for you",
        )

    internal fun normalizeToken(raw: String): String {
        val decomposed = Normalizer.normalize(raw.trim(), Normalizer.Form.NFKD)
        val stripped = DIACRITICS_REGEX.replace(decomposed, "")
        val alnum = NON_ALNUM_SPACE_REGEX.replace(stripped.lowercase(Locale.ROOT), " ")
        return MULTI_SPACE_REGEX.replace(alnum, " ").trim()
    }

    /**
     * Deterministically resolves the best matching [HomePage.Chip] for [descriptor]
     * using two priority tiers (`primaryAliases` first, then `secondaryAliases`) and
     * preferring exact token matches over substring matches.
     */
    fun matchHomeChip(
        descriptor: MoodDescriptor,
        chips: List<HomePage.Chip>,
    ): HomePage.Chip? {
        val eligible = chips.filter { !it.endpoint?.params.isNullOrBlank() && !isExcludedChip(it.title) }
        if (eligible.isEmpty()) return null
        return matchByAliases(
            candidates = eligible,
            titleOf = { it.title },
            primaryAliases = descriptor.primaryAliases,
            secondaryAliases = descriptor.secondaryAliases,
        )
    }

    /** Matches a fallback [MoodAndGenres.Item] from `FEmusic_moods_and_genres`. */
    fun matchMoodAndGenresItem(
        descriptor: MoodDescriptor,
        items: List<MoodAndGenres.Item>,
    ): MoodAndGenres.Item? {
        val eligible = items.filter { !isExcludedChip(it.title) }
        if (eligible.isEmpty()) return null
        return matchByAliases(
            candidates = eligible,
            titleOf = { it.title },
            primaryAliases = descriptor.primaryAliases,
            secondaryAliases = descriptor.secondaryAliases,
        )
    }

    private fun <T> matchByAliases(
        candidates: List<T>,
        titleOf: (T) -> String,
        primaryAliases: List<String>,
        secondaryAliases: List<String>,
    ): T? {
        val normalizedCandidates = candidates.map { it to normalizeToken(titleOf(it)) }

        fun findInTier(aliases: List<String>): T? {
            val normAliases = aliases.map(::normalizeToken).filter(String::isNotBlank)
            // Pass 1: exact normalized match
            for (alias in normAliases) {
                normalizedCandidates.firstOrNull { (_, normTitle) -> normTitle == alias }?.let { return it.first }
            }
            // Pass 2: word-boundary / contains match (preserve alias priority order)
            for (alias in normAliases) {
                normalizedCandidates
                    .firstOrNull { (_, normTitle) ->
                        normTitle.contains(alias) || (normTitle.length >= 4 && alias.contains(normTitle))
                    }?.let { return it.first }
            }
            return null
        }

        return findInTier(primaryAliases) ?: findInTier(secondaryAliases)
    }

    private fun isExcludedChip(title: String): Boolean {
        val norm = normalizeToken(title)
        return norm.contains("podcast") || norm.contains("episode") || norm.contains("episod")
    }

    /** True if the section title explicitly designates music videos, live performances, or podcasts. */
    fun isVideoOrLiveSectionTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return false
        val norm = normalizeToken(title)
        return VIDEO_OR_LIVE_SECTION_KEYWORDS.any { kw -> norm.contains(kw) }
    }

    /**
     * Clean audio filter applied upstream on every [SongItem]:
     * rejects podcasts, OMV/UGC music videos, 16:9 widescreen video thumbnails,
     * and obvious live/music-video titles so only clean audio tracks enter Quick Picks.
     */
    fun isCleanAudioSong(song: SongItem): Boolean {
        if (song.isPodcast) return false
        if (song.endpoint?.isPodcastEpisodeEndpoint == true) return false
        val videoType =
            song.endpoint
                ?.watchEndpointMusicSupportedConfigs
                ?.watchEndpointMusicConfig
                ?.musicVideoType
        if (videoType == MUSIC_VIDEO_TYPE_OMV || videoType == MUSIC_VIDEO_TYPE_UGC) return false

        val w = song.thumbnailWidth
        val h = song.thumbnailHeight
        if (w != null && h != null && h > 0 && w.toFloat() / h.toFloat() > WIDESCREEN_ASPECT_THRESHOLD) {
            return false
        }

        val lowerTitle = song.title.lowercase(Locale.ROOT)
        if (VIDEO_OR_LIVE_TITLE_MARKERS.any { marker -> lowerTitle.contains(marker) }) {
            return false
        }
        return true
    }

    /** Maps a `YouTube.home(params = ...)` mood chip response into clean [MoodContent]. */
    fun parseFromHomePage(
        page: HomePage,
        sourceChipTitle: String?,
    ): MoodContent {
        val sections = page.sections.filterNot { isVideoOrLiveSectionTitle(it.title) }
        val rawSections =
            sections.map { section ->
                val featuredPlaylists =
                    section.featuredCards.map { card ->
                        PlaylistItem(
                            id = card.id,
                            title = card.title,
                            author = card.subtitle?.let { moe.rukamori.archivetune.innertube.models.Artist(it, null) },
                            songCountText = null,
                            thumbnail = card.thumbnail,
                            playEndpoint = card.playEndpoint,
                            shuffleEndpoint = card.shuffleEndpoint,
                            radioEndpoint = card.radioEndpoint,
                        )
                    }
                SectionSlice(
                    title = section.title,
                    items = section.items + featuredPlaylists,
                    playEndpoint = section.playEndpoint,
                    isQuickPickPreferred = isQuickPickSection(section),
                )
            }
        return assembleContent(rawSections, sourceChipTitle)
    }

    /** Maps a fallback `YouTube.browse(browseId, params)` response into clean [MoodContent]. */
    fun parseFromBrowseResult(
        result: BrowseResult,
        sourceTitle: String?,
    ): MoodContent {
        val rawSections =
            result.items
                .filterNot { isVideoOrLiveSectionTitle(it.title) }
                .map { section ->
                    SectionSlice(
                        title = section.title.orEmpty(),
                        items = section.items,
                        playEndpoint = null,
                        isQuickPickPreferred = isQuickPickTitle(section.title),
                    )
                }
        return assembleContent(rawSections, sourceTitle)
    }

    /** Maps a final-resort `YouTube.searchSummary(...)` response into clean [MoodContent]. */
    fun parseFromSearchSummary(
        summary: SearchSummaryPage,
        sourceTitle: String?,
    ): MoodContent {
        val rawSections =
            summary.summaries
                .filterNot { isVideoOrLiveSectionTitle(it.title) }
                .map { group ->
                    SectionSlice(
                        title = group.title,
                        items = group.items,
                        playEndpoint = null,
                        isQuickPickPreferred = isQuickPickTitle(group.title),
                    )
                }
        return assembleContent(rawSections, sourceTitle)
    }

    private data class SectionSlice(
        val title: String,
        val items: List<YTItem>,
        val playEndpoint: WatchEndpoint?,
        val isQuickPickPreferred: Boolean,
    )

    private fun isQuickPickSection(section: HomePage.Section): Boolean =
        isQuickPickTitle(section.title) ||
            (section.numItemsPerColumn == 4 && section.items.any { it is SongItem })

    private fun isQuickPickTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return false
        val norm = normalizeToken(title)
        return QUICK_PICK_SECTION_KEYWORDS.any { kw -> norm.contains(kw) }
    }

    private fun assembleContent(
        slices: List<SectionSlice>,
        sourceChipTitle: String?,
    ): MoodContent {
        val preferredSongs = LinkedHashMap<String, SongItem>()
        val secondarySongs = LinkedHashMap<String, SongItem>()
        var quickPicksPlayEndpoint: WatchEndpoint? = null

        val playlists = LinkedHashMap<String, PlaylistItem>()
        val albums = LinkedHashMap<String, AlbumItem>()
        val artists = LinkedHashMap<String, ArtistItem>()

        for (slice in slices) {
            val sliceCleanSongs = mutableListOf<SongItem>()
            for (item in slice.items) {
                when (item) {
                    is PodcastItem, is EpisodeItem -> Unit
                    is SongItem -> {
                        if (isCleanAudioSong(item)) {
                            sliceCleanSongs += item
                            val dedupKey = normalizeToken("${item.title} ${item.artists.firstOrNull()?.name.orEmpty()}")
                            if (slice.isQuickPickPreferred) {
                                preferredSongs.putIfAbsent(dedupKey, item)
                            } else {
                                secondarySongs.putIfAbsent(dedupKey, item)
                            }
                        }
                    }

                    is PlaylistItem -> {
                        val key = normalizeToken(item.id.removePrefix("VL").ifBlank { item.title })
                        playlists.putIfAbsent(key, item)
                    }

                    is AlbumItem -> {
                        val key = normalizeToken("${item.title} ${item.artists?.firstOrNull()?.name.orEmpty()}")
                        albums.putIfAbsent(key, item)
                    }

                    is ArtistItem -> {
                        val key = normalizeToken(item.title)
                        artists.putIfAbsent(key, item)
                    }
                }
            }
            if (quickPicksPlayEndpoint == null && slice.isQuickPickPreferred && sliceCleanSongs.isNotEmpty()) {
                quickPicksPlayEndpoint = slice.playEndpoint
            }
        }

        val allSongs =
            buildList {
                val seenIds = HashSet<String>()
                preferredSongs.values.forEach { if (seenIds.add(it.id)) add(it) }
                secondarySongs.values.forEach { if (seenIds.add(it.id)) add(it) }
            }

        val quickPicks = allSongs.take(MAX_QUICK_PICKS)
        val radioSeedSongs = allSongs.drop(quickPicks.size)

        val playlistList = playlists.values.toList()
        val playlistCards = playlistList.map { it.toMoodCardModel() }
        val featuredPlaylists = playlistCards.take(FEATURED_PLAYLISTS_COUNT)
        val morePlaylists = playlistCards.drop(FEATURED_PLAYLISTS_COUNT).take(MAX_MORE_PLAYLISTS)

        val albumList = albums.values.take(MAX_ALBUMS)
        val albumCards = albumList.map { it.toMoodCardModel() }
        val artistCards = artists.values.take(MAX_ARTISTS).map { it.toMoodCardModel() }

        return MoodContent(
            quickPicks = quickPicks.toImmutableItems(),
            quickPicksPlayEndpoint = quickPicksPlayEndpoint,
            radioSeedSongs = radioSeedSongs.toImmutableItems(),
            featuredPlaylists = featuredPlaylists.toImmutableItems(),
            morePlaylists = morePlaylists.toImmutableItems(),
            albums = albumCards.toImmutableItems(),
            artists = artistCards.toImmutableItems(),
            playablePlaylists = playlistList.toImmutableItems(),
            playableAlbums = albumList.toImmutableItems(),
            sourceChipTitle = sourceChipTitle,
        )
    }

    private fun PlaylistItem.toMoodCardModel(): HomeCardModel {
        val subtitleText =
            listOfNotNull(
                HomePage.Section.sanitizeSubtitleText(author?.name),
                songCountText?.takeIf { it.isNotBlank() },
            ).distinct().joinToString(" · ").takeIf { it.isNotBlank() }
        return HomeCardModel(
            id = "mood_pl_$id",
            title = title,
            subtitle = subtitleText,
            artworkUrl = thumbnail,
            kind = MediaCardKind.Playlist,
            category = HomeItemCategory.EDITORIAL_PLAYLIST,
            hasBakedArtworkTitle = HomeLayoutComposer.hasBakedArtworkTitle(this),
            target = HomeItemTarget.YouTube(this),
        )
    }

    private fun AlbumItem.toMoodCardModel(): HomeCardModel {
        val artistText = artists?.joinToString { it.name }?.takeIf { it.isNotBlank() }
        val subtitleText =
            listOfNotNull(artistText, year?.toString()).joinToString(" · ").takeIf { it.isNotBlank() }
        return HomeCardModel(
            id = "mood_alb_$browseId",
            title = title,
            subtitle = subtitleText,
            artworkUrl = thumbnail,
            kind = MediaCardKind.Album,
            category = HomeItemCategory.ALBUM,
            hasBakedArtworkTitle = false,
            target = HomeItemTarget.YouTube(this),
        )
    }

    private fun ArtistItem.toMoodCardModel(): HomeCardModel =
        HomeCardModel(
            id = "mood_art_$id",
            title = title,
            subtitle = monthlyListenerCountText ?: subscriberCountText,
            artworkUrl = thumbnail,
            kind = MediaCardKind.Artist,
            category = HomeItemCategory.ARTIST,
            hasBakedArtworkTitle = false,
            target = HomeItemTarget.YouTube(this),
        )
}
