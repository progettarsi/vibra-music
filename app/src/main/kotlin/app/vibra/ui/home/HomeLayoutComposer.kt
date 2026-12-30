/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import app.vibra.algo.home.AlgoHomeSection
import app.vibra.canvas.FollowedArtistUpcoming
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfItem
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.isLikedSongsPlaylistId
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.extensions.hasBlockedArtist
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.AlbumReleaseType
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem

/**
 * Input for one composition pass on `Dispatchers.Default`.
 */
data class HomeCompositionInput(
    val sessionId: String,
    val speedDialItems: List<LocalItem> = emptyList(),
    val keepListening: List<LocalItem> = emptyList(),
    val localQuickAccessExtras: List<LocalItem> = emptyList(),
    val quickPicks: List<Song> = emptyList(),
    val forgottenFavorites: List<Song> = emptyList(),
    val favoritePlaylist: HomeFavoritePlaylistBundle? = null,
    val algoSections: List<AlgoHomeSection> = emptyList(),
    val blendedShelves: List<HomeShelf> = emptyList(),
    val shelfScores: Map<String, Double> = emptyMap(),
    val communitySection: HomePage.Section? = null,
    val rawPodcastShelves: List<HomeShelf> = emptyList(),
    val upcomingReleases: List<FollowedArtistUpcoming> = emptyList(),
    val separatePodcasts: Boolean = false,
    val isPodcastMode: Boolean = false,
    val labels: HomeComposerLabels = HomeComposerLabels(),
    val currentYear: Int = Calendar.getInstance().get(Calendar.YEAR),
    val forYouExposure: ForYouExposureSnapshot = ForYouExposureSnapshot.EMPTY,
    val ignoredItemCounts: Map<String, Int> = emptyMap(),
    val ignoreCooldownThreshold: Int = 3,
    val nowMs: Long = System.currentTimeMillis(),
    val sessionSeed: Long = 0L,
)

/**
 * Pure, deterministic, off-main-thread layout composer for the Mobile Homepage.
 *
 * Key invariants enforced here:
 * 1. **Flat blocks only**: Coupled Lead + Child sections emit as two adjacent independent
 *    [HomeBlock] entries (`lead.spacingAfter = INTRA_SECTION`, `child.spacingAfter = SECTION`),
 *    never wrapped in a composite container item.
 * 2. **Strict semantic truth**:
 *    - `"Your favourites"` ONLY on real local Room user playlists / Liked Songs.
 *    - `"Your mixes"` ONLY on strict personalized mixes (`YT RD...` personal mixes / Supermix /
 *      My Mix / Discover Mix / Replay Mix, Spotify *Made For You* / Daily Mix / Discover Weekly /
 *      Release Radar / Daylist / On Repeat). NEVER on generic editorial playlists like *"Hits of 2026"*.
 *    - `"New release"` ONLY on explicitly verified new-release shelves OR albums whose metadata
 *      year matches [HomeCompositionInput.currentYear].
 * 3. **Homogeneous grids & strict size capping**:
 *    - Every non-Slot-0 grid contains items of ONE homogeneous [HomeItemCategory].
 *    - Default grid size is `3×1` (3 items). Artists are ALWAYS `3×1`. `3×2` (6 items) is allowed
 *      at most ONCE per entire session and ONLY for `>= 6` strict [HomeItemCategory.PERSONAL_MIX].
 *    - `3×4` or > 6 items are strictly forbidden.
 * 4. **Viewport-Height Cooldown & Anti-Spam**:
 *    - Heavy families (`WIDE_COVER`, `WIDE_BLEED`, `BENTO_ONE_PLUS_TWO`, `RHYTHMIC_QUAD`, `RHYTHMIC_SOLO`)
 *      require `>= 1150 dp` (~1.5× viewport) between repeats.
 *    - Compact families (`TRACKLIST`, `THREE_COL_*`, `RHYTHMIC_DUO`, `UPCOMING_RELEASES`) require
 *      `>= 780 dp` (~1.0× viewport) between repeats, and NEVER two `ThreeColGrid` blocks consecutively.
 *    - **No spam fallback**: if all remaining units violate cooldown, they are discarded/held in
 *      reserve rather than forced back-to-back.
 * 5. **Strict case-insensitive deduplication**: lowercase + NFKD diacritic strip + punctuation strip
 *    on every artist, album, song, playlist, and podcast key (`MILES` == `Miles`).
 * 6. **Append-Only Session Lock & Thread-Safety** via [HomeFeedSessionLedger]: synchronized,
 *    guaranteed unique `HomeBlock.key`s across N consecutive reload cycles.
 */
object HomeLayoutComposer {
    internal const val HEAVY_COOLDOWN_DP = 1150f
    internal const val COMPACT_COOLDOWN_DP = 780f
    internal const val RELAXED_FAMILY_GAP_DP = 220f
    private const val TRACKLIST_SIZE = 3

    private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{N}]+")
    private val EDITION_PAREN_REGEX = Regex("\\s*\\([^)]*(?:deluxe|edition|remaster|bonus|explicit|clean|version|expanded|anniversary)[^)]*\\)", RegexOption.IGNORE_CASE)
    private val TOPIC_SUFFIX_REGEX = Regex("\\s*-\\s*topic$", RegexOption.IGNORE_CASE)

    /** Strict personalized mix titles (Spotify Made For You + YouTube Music personal mixes). */
    private val STRICT_PERSONAL_MIX_TITLES =
        listOf(
            "supermix",
            "my mix",
            "discover mix",
            "replay mix",
            "new release mix",
            "archive mix",
            "il mio mix",
            "mix per te",
            "mix personale",
            "daily mix",
            "discover weekly",
            "release radar",
            "daylist",
            "on repeat",
            "repeat rewind",
            "time capsule",
            "mix del giorno",
            "scoperte della settimana",
            "radar delle novit",
            "made for ",
            "creato per ",
            "creati per ",
            "your top songs",
            "i tuoi brani preferiti",
            "blend",
        )

    /** Editorial / curated / chart playlist keywords whose covers carry baked-in graphic typography. */
    private val EDITORIAL_PLAYLIST_KEYWORDS =
        listOf(
            "hits of ",
            "happy hits",
            "hot hits",
            "today's top hits",
            "top hits",
            "pop hits",
            "indie hits",
            "metal hits",
            "grime hits",
            "phonk hits",
            "afropop hits",
            "rock hits",
            "rap hits",
            "dance hits",
            "christmas hits",
            "summer hits",
            "raptopia",
            "trending",
            "top 50",
            "top 100",
            "top 20",
            "viral 50",
            "charts",
            "classific",
            "this is ",
            "hip hop italiano",
            "rap italiano",
            "trap italia",
            "graffiti pop",
            "anni '",
            "anni 80",
            "anni 90",
            "anni 00",
            "anni 10",
            "anni 20",
            "focus mix",
            "workout mix",
            "chill mix",
            "energy mix",
            "party mix",
            "sleep mix",
            "commute mix",
            "essentials",
            "best of ",
            "ultimate ",
        )

    /** Strict new-release shelf title indicators (never generic single word "new"). */
    private val STRICT_NEW_RELEASE_SHELF_PHRASES =
        listOf(
            "new release",
            "new releases",
            "new music",
            "nuove uscite",
            "ultime uscite",
            "uscite della settimana",
            "nuova musica",
            "release radar",
            "radar delle novit",
            "fresh finds",
            "just released",
            "appena uscit",
        )

    private val YT_STRICT_PERSONAL_MIX_PREFIXES =
        listOf("RDTMAK", "RDMM", "RDEM", "RDAMPL", "RDAMVM")

    private val YT_EDITORIAL_PLAYLIST_PREFIXES =
        listOf("RDCLAK", "PL4fGSI1pDJn")

    // ── Strict Normalization & Canonical Keys ────────────────────────────────────────

    /**
     * Strict case-insensitive, diacritic-insensitive, punctuation-stripped normalization token:
     * `"MILES"`, `"Miles"`, `"  miles! "` all collapse to `"miles"`.
     */
    fun normalizeKeyToken(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val stripped =
            raw
                .trim()
                .replace(TOPIC_SUFFIX_REGEX, "")
                .replace(EDITION_PAREN_REGEX, "")
        val decomposed = Normalizer.normalize(stripped, Normalizer.Form.NFKD)
        val noMarks =
            buildString(decomposed.length) {
                for (ch in decomposed) {
                    if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                        append(ch)
                    }
                }
            }
        return noMarks
            .lowercase(Locale.ROOT)
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
    }

    fun canonicalArtistKey(name: String?): String? =
        normalizeKeyToken(name).takeIf { it.isNotEmpty() }?.let { "artist:$it" }

    fun canonicalAlbumKey(title: String?, primaryArtist: String?): String? {
        val t = normalizeKeyToken(title)
        if (t.isEmpty()) return null
        val a = normalizeKeyToken(primaryArtist)
        return "album:$t|$a"
    }

    fun canonicalSongKey(title: String?, primaryArtist: String?): String? {
        val t = normalizeKeyToken(title)
        if (t.isEmpty()) return null
        val a = normalizeKeyToken(primaryArtist)
        return "song:$t|$a"
    }

    fun canonicalPlaylistKey(title: String?): String? =
        normalizeKeyToken(title).takeIf { it.isNotEmpty() }?.let { "playlist:$it" }

    fun canonicalPodcastKey(title: String?): String? =
        normalizeKeyToken(title).takeIf { it.isNotEmpty() }?.let { "podcast:$it" }

    fun canonicalLocalKey(item: LocalItem): String? =
        when (item) {
            is Artist -> canonicalArtistKey(item.title)
            is Album -> canonicalAlbumKey(item.title, item.artists.firstOrNull()?.name)
            is Playlist ->
                if (isLikedSongsPlaylistId(item.id)) "playlist:liked" else canonicalPlaylistKey(item.title)
            is Song ->
                if (item.song.isPodcast) {
                    canonicalPodcastKey(item.title)
                } else {
                    canonicalSongKey(item.title, item.artists.firstOrNull()?.name)
                }
        }

    fun canonicalYouTubeKey(item: YTItem): String? =
        when (item) {
            is ArtistItem -> canonicalArtistKey(item.title)
            is AlbumItem -> canonicalAlbumKey(item.title, item.artists?.firstOrNull()?.name)
            is PlaylistItem ->
                if (isLikedSongsPlaylistId(item.id) || isLikedSongsArtworkUrl(item.thumbnail)) {
                    "playlist:liked"
                } else {
                    canonicalPlaylistKey(item.title)
                }
            is SongItem ->
                if (item.isPodcast) {
                    canonicalPodcastKey(item.title)
                } else {
                    canonicalSongKey(item.title, item.artists.firstOrNull()?.name)
                }
            is PodcastItem -> canonicalPodcastKey(item.title)
            is EpisodeItem -> canonicalPodcastKey(item.title)
        }

    fun canonicalSpotifyKey(item: SpotifyHomeFeedItem): String? =
        when (item) {
            is SpotifyHomeFeedItem.Artist -> canonicalArtistKey(item.name)
            is SpotifyHomeFeedItem.Album -> canonicalAlbumKey(item.name, item.artists.firstOrNull()?.name)
            is SpotifyHomeFeedItem.Playlist -> canonicalPlaylistKey(item.name)
        }

    fun canonicalShelfItemKey(item: HomeShelfItem): String? =
        when (item) {
            is HomeShelfItem.YouTube -> canonicalYouTubeKey(item.item)
            is HomeShelfItem.Spotify -> canonicalSpotifyKey(item.item)
        }

    // ── Semantic Classification Predicates ───────────────────────────────────────────

    fun isStrictPersonalMixShelfTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return false
        if (app.vibra.home.HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(title)) return false
        val lower = title.lowercase(Locale.ROOT)
        if ("hits" in lower || "chart" in lower || "trending" in lower || "top " in lower) return false
        return "your mix" in lower ||
            "i tuoi mix" in lower ||
            "mixed for you" in lower ||
            "mix per te" in lower ||
            "made for " in lower ||
            "creati per " in lower ||
            "creato per " in lower ||
            "daily mix" in lower ||
            "supermix" in lower
    }

    fun isStrictNewReleaseShelfTitle(title: String?): Boolean {
        if (title.isNullOrBlank()) return false
        val lower = title.lowercase(Locale.ROOT)
        return STRICT_NEW_RELEASE_SHELF_PHRASES.any { it in lower }
    }

    fun isStrictPersonalMix(item: YTItem): Boolean {
        if (item !is PlaylistItem) return false
        if (isLikedSongsPlaylistId(item.id) || isLikedSongsArtworkUrl(item.thumbnail)) return false
        if (app.vibra.home.HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(item.title)) return false
        val lower = item.title.lowercase(Locale.ROOT)
        if ("hits of " in lower || "chart" in lower || "top 50" in lower || "top 100" in lower) return false
        if (STRICT_PERSONAL_MIX_TITLES.any { it in lower }) return true
        // Only treat YouTube RD personal mix prefixes as personal mixes when not generic editorial hits
        return YT_STRICT_PERSONAL_MIX_PREFIXES.any { item.id.startsWith(it) } &&
            EDITORIAL_PLAYLIST_KEYWORDS.none { it in lower }
    }

    fun isStrictPersonalMix(item: SpotifyHomeFeedItem): Boolean {
        if (item !is SpotifyHomeFeedItem.Playlist) return false
        if (app.vibra.home.HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(item.name)) return false
        val lower = item.name.lowercase(Locale.ROOT)
        if (!item.madeForUsername.isNullOrBlank()) return true
        return STRICT_PERSONAL_MIX_TITLES.any { it in lower }
    }

    fun isEditorialPlaylist(item: YTItem): Boolean {
        if (item !is PlaylistItem) return false
        if (isLikedSongsPlaylistId(item.id) || isLikedSongsArtworkUrl(item.thumbnail)) return false
        if (isStrictPersonalMix(item)) return false
        if (app.vibra.home.HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(item.title)) return true
        val lower = item.title.lowercase(Locale.ROOT)
        val authorName = item.author?.name.orEmpty()
        val isOfficialYtAuthor =
            authorName.isBlank() ||
                authorName.equals("YouTube Music", ignoreCase = true) ||
                authorName.equals("YouTube", ignoreCase = true)
        return YT_EDITORIAL_PLAYLIST_PREFIXES.any { item.id.startsWith(it) } ||
            EDITORIAL_PLAYLIST_KEYWORDS.any { it in lower } ||
            (isOfficialYtAuthor && ("hits" in lower || "top " in lower || "chart" in lower || "202" in lower || "mix" in lower))
    }

    fun isEditorialPlaylist(item: SpotifyHomeFeedItem): Boolean {
        if (item !is SpotifyHomeFeedItem.Playlist) return false
        if (isStrictPersonalMix(item)) return false
        if (app.vibra.home.HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(item.name)) return true
        val lower = item.name.lowercase(Locale.ROOT)
        val isSpotifyOwner = item.ownerName.equals("Spotify", ignoreCase = true)
        return isSpotifyOwner || EDITORIAL_PLAYLIST_KEYWORDS.any { it in lower }
    }

    fun classifyYouTubeItem(item: YTItem): HomeItemCategory =
        when (item) {
            is PodcastItem, is EpisodeItem -> HomeItemCategory.PODCAST
            is SongItem -> if (item.isPodcast) HomeItemCategory.PODCAST else HomeItemCategory.SONG
            is ArtistItem -> HomeItemCategory.ARTIST
            is AlbumItem -> HomeItemCategory.ALBUM
            is PlaylistItem ->
                when {
                    isStrictPersonalMix(item) -> HomeItemCategory.PERSONAL_MIX
                    isEditorialPlaylist(item) -> HomeItemCategory.EDITORIAL_PLAYLIST
                    else -> HomeItemCategory.USER_OR_PUBLIC_PLAYLIST
                }
        }

    fun classifySpotifyItem(item: SpotifyHomeFeedItem): HomeItemCategory =
        when (item) {
            is SpotifyHomeFeedItem.Artist -> HomeItemCategory.ARTIST
            is SpotifyHomeFeedItem.Album -> HomeItemCategory.ALBUM
            is SpotifyHomeFeedItem.Playlist ->
                when {
                    isStrictPersonalMix(item) -> HomeItemCategory.PERSONAL_MIX
                    isEditorialPlaylist(item) -> HomeItemCategory.EDITORIAL_PLAYLIST
                    else -> HomeItemCategory.USER_OR_PUBLIC_PLAYLIST
                }
        }

    /**
     * Determines whether a playlist/mix cover already has baked-in graphic typography
     * (Spotify official editorial & Made For You, YouTube Music official Mixes/Charts/Hits),
     * so editorial/mix grids suppress redundant external or overlay titles and text scrims.
     */
    fun hasBakedArtworkTitle(item: YTItem): Boolean {
        val cat = classifyYouTubeItem(item)
        return cat == HomeItemCategory.PERSONAL_MIX || cat == HomeItemCategory.EDITORIAL_PLAYLIST
    }

    fun hasBakedArtworkTitle(item: SpotifyHomeFeedItem): Boolean {
        val cat = classifySpotifyItem(item)
        return cat == HomeItemCategory.PERSONAL_MIX || cat == HomeItemCategory.EDITORIAL_PLAYLIST
    }

    /** Formats a track duration in seconds as `m:ss` (or `h:mm:ss`), or `null` when unavailable. */
    fun formatDurationSeconds(seconds: Int?): String? {
        if (seconds == null || seconds <= 0) return null
        val hours = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }

    /** Extracts podcast shelves from both YouTube HomePage sections and Spotify sections. */
    fun extractPodcastShelves(
        sections: List<HomePage.Section>,
        spotifyFeed: SpotifyHomeFeed?,
        podcastChipSelected: Boolean,
        podcastsLabel: String,
    ): List<HomeShelf> {
        val out = mutableListOf<HomeShelf>()
        sections.forEachIndexed { idx, section ->
            val isPodcastSection =
                podcastChipSelected ||
                    isPodcastKeyword(section.title) ||
                    section.items.any { it.isPodcastContent() }
            if (!isPodcastSection) return@forEachIndexed
            val raw =
                if (podcastChipSelected || isPodcastKeyword(section.title)) {
                    section.items
                } else {
                    section.items.filter { it.isPodcastContent() }
                }
            if (raw.isEmpty()) return@forEachIndexed
            out +=
                HomeShelf(
                    key = "podcast_yt_${section.title}_${raw.first().id}_$idx",
                    title = section.title.takeIf { it.isNotBlank() } ?: podcastsLabel,
                    source = app.vibra.home.HomeShelfSource.YOUTUBE,
                    items = raw.map { HomeShelfItem.YouTube(it) },
                    browseId = section.endpoint?.browseId,
                    isPersonalMixShelf = false,
                    originalIndex = idx,
                )
        }
        spotifyFeed?.sections.orEmpty().forEachIndexed { idx, section ->
            val isSpotifyPodcast =
                section.typename == "HomePodcastsSectionData" ||
                    section.typename == "HomeShowsSectionData" ||
                    isPodcastKeyword(section.title)
            if (!isSpotifyPodcast || section.items.isEmpty()) return@forEachIndexed
            out +=
                HomeShelf(
                    key = "podcast_sp_${section.sectionUri.ifBlank { idx.toString() }}",
                    title = section.title?.takeIf { it.isNotBlank() } ?: podcastsLabel,
                    source = app.vibra.home.HomeShelfSource.SPOTIFY,
                    items = section.items.map { HomeShelfItem.Spotify(it) },
                    browseId = null,
                    isPersonalMixShelf = false,
                    originalIndex = idx,
                )
        }
        return out
    }

    /** Convenience one-shot composition (fresh ledger). */
    fun compose(input: HomeCompositionInput): HomeComposedFeed =
        HomeFeedSessionLedger().composeOrAppend(input)

    // ── Internal macro-unit pipeline ────────────────────────────────────────────────

    internal data class HomeMacroUnit(
        val id: String,
        val primaryFamily: HomeBlockFamily,
        val visualWeight: VisualWeight,
        val blocks: List<HomeBlock>,
    ) {
        val startsWithThreeCol: Boolean get() = blocks.firstOrNull() is HomeBlock.ThreeColGrid
        val endsWithThreeCol: Boolean get() = blocks.lastOrNull() is HomeBlock.ThreeColGrid
        val estimatedHeightDp: Float get() = blocks.sumOf { it.estimatedHeightDp().toDouble() }.toFloat()
    }

    internal fun minCooldownDpFor(family: HomeBlockFamily): Float =
        when (family) {
            HomeBlockFamily.WIDE_COVER,
            HomeBlockFamily.WIDE_BLEED,
            HomeBlockFamily.BENTO_ONE_PLUS_TWO,
            HomeBlockFamily.RHYTHMIC_QUAD,
            HomeBlockFamily.RHYTHMIC_SOLO,
            -> HEAVY_COOLDOWN_DP

            HomeBlockFamily.QUICK_ACCESS,
            HomeBlockFamily.TRACKLIST,
            HomeBlockFamily.THREE_COL_ARTISTS,
            HomeBlockFamily.THREE_COL_MIXES,
            HomeBlockFamily.THREE_COL_EDITORIAL_PORTRAIT,
            HomeBlockFamily.THREE_COL_PODCASTS,
            HomeBlockFamily.THREE_COL_MEDIA,
            HomeBlockFamily.RHYTHMIC_DUO,
            HomeBlockFamily.UPCOMING_RELEASES,
            -> COMPACT_COOLDOWN_DP
        }

    internal fun buildUnits(
        input: HomeCompositionInput,
        seenCanonicalKeys: MutableSet<String>,
        seenShelfKeys: MutableSet<String>,
        allowSlot0: Boolean,
        allowFavorites: Boolean,
        allowUpcoming: Boolean,
        allowThreeByTwoPersonalMix: Boolean,
        appendBatchIndex: Int,
    ): BuiltBatch {
        val labels = input.labels
        val batchPrefix = if (appendBatchIndex == 0) "" else "b${appendBatchIndex}_"

        if (input.separatePodcasts && input.isPodcastMode) {
            return buildPodcastOnlyBatch(
                input = input,
                seenCanonicalKeys = seenCanonicalKeys,
                seenShelfKeys = seenShelfKeys,
                batchPrefix = batchPrefix,
            )
        }

        val slot0Block: HomeBlock.QuickAccessRow? =
            if (allowSlot0) {
                buildQuickAccessRow(input, seenCanonicalKeys, labels)
            } else {
                null
            }
        val slot0AdjacentKeys: Set<String> =
            slot0Block?.items.orEmpty().flatMapTo(HashSet()) { it.adjacentIdentityKeys() }
        val knownSongDurations: Map<String, Int> = buildKnownSongDurations(input)

        val units = mutableListOf<HomeMacroUnit>()
        var usedThreeByTwoMix = false

        // 1. "Your favourites" Wide Bleed Tipo B + GroupedTracklist (STRICTLY local Room bundle with >= 3 tracks)
        var consumedFavorites = false
        if (allowFavorites) {
            buildFavoritesUnit(
                bundle = input.favoritePlaylist,
                seenCanonicalKeys = seenCanonicalKeys,
                labels = labels,
                batchPrefix = batchPrefix,
                slot0AdjacentKeys = slot0AdjacentKeys,
            )?.let {
                units += it
                consumedFavorites = true
            }
        }

        // 2. Upcoming releases from followed artists
        var consumedUpcoming = false
        if (allowUpcoming && input.upcomingReleases.isNotEmpty()) {
            val block =
                HomeBlock.UpcomingReleases(
                    key = "${batchPrefix}upcoming_releases",
                    items = input.upcomingReleases.toImmutableItems(),
                )
            units +=
                HomeMacroUnit(
                    id = block.key,
                    primaryFamily = HomeBlockFamily.UPCOMING_RELEASES,
                    visualWeight = VisualWeight.LIGHT,
                    blocks = listOf(block),
                )
            consumedUpcoming = true
        }

        // 3. Blended YouTube + Spotify shelves (strict category homogeneity + top-3 taste selection)
        var wideCoverCount = 0
        var mixCoupledCount = 0
        var bentoCount = 0
        var rhythmicIndex = 0
        val looseSongs = mutableListOf<HomeTrackRowModel>()
        val looseAlbums = mutableListOf<HomeCardModel>()
        val looseUserPlaylists = mutableListOf<HomeCardModel>()

        val inMemorySongsByArtist: Map<String, List<HomeTrackRowModel>> =
            buildInMemorySongsByArtist(input, knownSongDurations)

        for ((shelfIdx, shelf) in input.blendedShelves.withIndex()) {
            if (!seenShelfKeys.add(shelf.key)) continue
            val header = shelf.title?.takeIf { it.isNotBlank() }?.let { HomeSectionHeaderMeta(it, shelf.browseId) }
            val shelfKeySafe = "${batchPrefix}sh_${shelfIdx}_${shelf.key.hashCode().toUInt()}"
            val shelfTasteBase = input.shelfScores[shelf.key] ?: 0.0
            val isStrictReleaseShelf = isStrictNewReleaseShelfTitle(shelf.title)

            // Filter already-seen items strictly via case-insensitive canonical key
            val freshItems =
                shelf.items.filter { item ->
                    val canon = canonicalShelfItemKey(item)
                    canon == null || canon !in seenCanonicalKeys
                }
            if (freshItems.isEmpty()) continue

            // Extract pure song rows first
            val songRows =
                freshItems.mapNotNull { item ->
                    val song = (item as? HomeShelfItem.YouTube)?.item as? SongItem ?: return@mapNotNull null
                    if (song.isPodcast) return@mapNotNull null
                    song.toTrackRow(knownSongDurations)
                }
            if (songRows.size >= TRACKLIST_SIZE && songRows.size * 2 >= freshItems.size) {
                val picked = takeUniqueTracks(songRows, TRACKLIST_SIZE, seenCanonicalKeys, minRequired = TRACKLIST_SIZE)
                if (picked.size == TRACKLIST_SIZE) {
                    val block =
                        HomeBlock.GroupedTracklist(
                            key = "${shelfKeySafe}_tracks",
                            tracks = picked.toImmutableItems(),
                            sectionHeader = header ?: HomeSectionHeaderMeta(labels.songsLabel, shelf.browseId),
                        )
                    units +=
                        HomeMacroUnit(
                            id = block.key,
                            primaryFamily = HomeBlockFamily.TRACKLIST,
                            visualWeight = VisualWeight.LIGHT,
                            blocks = listOf(block),
                        )
                    continue
                }
            }

            // Convert remaining non-podcast items to typed cards with taste score
            val typedCards =
                freshItems.mapIndexedNotNull { itemIdx, shelfItem ->
                    val card = shelfItem.toHomeCard(labels, isStrictReleaseShelf, input.currentYear) ?: return@mapIndexedNotNull null
                    if (card.isPodcast || card.category == HomeItemCategory.PODCAST) return@mapIndexedNotNull null
                    val positionalScore = shelfTasteBase + (freshItems.size - itemIdx) * 0.001
                    card.copy(tasteScore = positionalScore)
                }
            if (typedCards.isEmpty()) {
                looseSongs += songRows
                continue
            }

            // Partition into STRICTLY homogeneous category buckets (never mix Albums + Editorial + Public Playlists).
            // Try buckets by descending size so a mixed shelf with e.g. 2 artists + 4 albums still emits a valid unit.
            val byCategory = typedCards.groupBy { it.category }
            val orderedCategories =
                byCategory.entries
                    .filter { it.key != HomeItemCategory.SONG && it.key != HomeItemCategory.PODCAST }
                    .sortedByDescending { it.value.size }
            if (orderedCategories.isEmpty()) {
                looseSongs += songRows
                continue
            }

            val unitsBeforeShelf = units.size
            val looseBeforeShelf = looseAlbums.size + looseUserPlaylists.size
            for (entry in orderedCategories) {
                if (units.size > unitsBeforeShelf || (looseAlbums.size + looseUserPlaylists.size) > looseBeforeShelf) {
                    break
                }
                val category = entry.key
                val categoryCards = entry.value.sortedByDescending { it.tasteScore }

                when (category) {
                // A) Artists -> ALWAYS strictly 3x1 (NEVER 3x2)
                HomeItemCategory.ARTIST -> {
                    val picked = takeUniqueCards(categoryCards, 3, seenCanonicalKeys, minRequired = 3)
                    if (picked.size == 3) {
                        val block =
                            HomeBlock.ThreeColGrid(
                                key = "${shelfKeySafe}_artists",
                                items = picked.toImmutableItems(),
                                variant = ThreeColVariant.ARTISTS,
                                sectionHeader = header ?: HomeSectionHeaderMeta(labels.artistsLabel, shelf.browseId),
                            )
                        units +=
                            HomeMacroUnit(
                                id = block.key,
                                primaryFamily = HomeBlockFamily.THREE_COL_ARTISTS,
                                visualWeight = VisualWeight.LIGHT,
                                blocks = listOf(block),
                            )
                    }
                }

                // B) Strict Personal Mixes ONLY -> WideBleed("Your mixes") + 3x1 (or single session 3x2) Editorial Mixes Grid
                HomeItemCategory.PERSONAL_MIX -> {
                    if (mixCoupledCount == 0 && categoryCards.size >= 4) {
                        val orderedMixLeadCandidates =
                            if (slot0AdjacentKeys.isEmpty()) {
                                categoryCards
                            } else {
                                categoryCards.filterNot { it.collidesWithAny(slot0AdjacentKeys) } +
                                    categoryCards.filter { it.collidesWithAny(slot0AdjacentKeys) }
                            }
                        val lead = takeUniqueCards(orderedMixLeadCandidates, 1, seenCanonicalKeys, minRequired = 1).firstOrNull()
                        val remainingForGrid = categoryCards.filterNot { it.id == lead?.id }
                        val canUse3x2 = allowThreeByTwoPersonalMix && !usedThreeByTwoMix && remainingForGrid.size >= 6
                        val childLimit = if (canUse3x2) 6 else 3
                        val children = takeUniqueCards(remainingForGrid, childLimit, seenCanonicalKeys, minRequired = 3)
                        if (lead != null && children.size >= 3) {
                            val finalChildren = if (children.size >= 6 && canUse3x2) {
                                usedThreeByTwoMix = true
                                children.take(6)
                            } else {
                                children.take(3)
                            }
                            val groupId = "${shelfKeySafe}_mix_group"
                            val leadBlock =
                                HomeBlock.WideBleedCard(
                                    key = "${shelfKeySafe}_mix_lead",
                                    card = lead,
                                    kicker = labels.yourMixesKicker,
                                    description = null,
                                    isPodcast = false,
                                    suppressKickerWhenSectionTitled = true,
                                    sectionHeader = header ?: HomeSectionHeaderMeta(labels.mixesLabel, shelf.browseId),
                                    spacingAfter = HomeBlockSpacing.INTRA_SECTION,
                                    couplingGroupId = groupId,
                                )
                            val childBlock =
                                HomeBlock.ThreeColGrid(
                                    key = "${shelfKeySafe}_mix_grid",
                                    items = finalChildren.toImmutableItems(),
                                    variant = ThreeColVariant.EDITORIAL_MIXES,
                                    sectionHeader = null,
                                    spacingAfter = HomeBlockSpacing.SECTION,
                                    couplingGroupId = groupId,
                                )
                            units +=
                                HomeMacroUnit(
                                    id = groupId,
                                    primaryFamily = HomeBlockFamily.WIDE_BLEED,
                                    visualWeight = VisualWeight.HEAVY,
                                    blocks = listOf(leadBlock, childBlock),
                                )
                            mixCoupledCount++
                        }
                    } else if (categoryCards.size >= 3) {
                        val canUse3x2 = allowThreeByTwoPersonalMix && !usedThreeByTwoMix && categoryCards.size >= 6
                        val picked = takeUniqueCards(categoryCards, if (canUse3x2) 6 else 3, seenCanonicalKeys, minRequired = 3)
                        if (picked.size >= 3) {
                            val finalItems =
                                if (picked.size >= 6 && canUse3x2) {
                                    usedThreeByTwoMix = true
                                    picked.take(6)
                                } else {
                                    picked.take(3)
                                }
                            val block =
                                HomeBlock.ThreeColGrid(
                                    key = "${shelfKeySafe}_mix_solo_grid",
                                    items = finalItems.toImmutableItems(),
                                    variant = ThreeColVariant.EDITORIAL_MIXES,
                                    sectionHeader = header ?: HomeSectionHeaderMeta(labels.mixesLabel, shelf.browseId),
                                )
                            units +=
                                HomeMacroUnit(
                                    id = block.key,
                                    primaryFamily = HomeBlockFamily.THREE_COL_MIXES,
                                    visualWeight = VisualWeight.MEDIUM,
                                    blocks = listOf(block),
                                )
                        }
                    }
                }

                // C) Editorial Playlists (e.g. Discover Weekly / Happy Hits! / Raptopia / Hits of 2026) ->
                //    STRICTLY 3x1 EDITORIAL_PORTRAIT (semivertical, NO text overlay, NO text below, NEVER "Your mixes")
                HomeItemCategory.EDITORIAL_PLAYLIST -> {
                    val picked = takeUniqueCards(categoryCards, 3, seenCanonicalKeys, minRequired = 3)
                    if (picked.size == 3) {
                        val block =
                            HomeBlock.ThreeColGrid(
                                key = "${shelfKeySafe}_editorial_portrait",
                                items = picked.toImmutableItems(),
                                variant = ThreeColVariant.EDITORIAL_PORTRAIT,
                                sectionHeader = header ?: HomeSectionHeaderMeta(labels.editorialLabel, shelf.browseId),
                            )
                        units +=
                            HomeMacroUnit(
                                id = block.key,
                                primaryFamily = HomeBlockFamily.THREE_COL_EDITORIAL_PORTRAIT,
                                visualWeight = VisualWeight.MEDIUM,
                                blocks = listOf(block),
                            )
                    }
                }

                // D) Albums -> Wide Cover Card Tipo A (photographic album covers only) + Bento 1+2 / Duo / Quad / 3x1 Media
                HomeItemCategory.ALBUM -> {
                    val eligibleAlbums =
                        categoryCards.filter { !it.artworkUrl.isNullOrBlank() && !it.hasBakedArtworkTitle }
                    val albumLeadCandidate =
                        eligibleAlbums.firstOrNull { !it.collidesWithAny(slot0AdjacentKeys) }
                            ?: eligibleAlbums.firstOrNull()
                    if ((isStrictReleaseShelf || wideCoverCount == 0) && wideCoverCount < 2 && albumLeadCandidate != null) {
                        val lead = takeUniqueCards(listOf(albumLeadCandidate), 1, seenCanonicalKeys, minRequired = 1).firstOrNull()
                        if (lead != null) {
                            val metadataLine = buildWideCoverMetadata(lead, labels)
                            val shelfExtraTracks =
                                shelf.items
                                    .mapNotNull { (it as? HomeShelfItem.YouTube)?.item as? SongItem }
                                    .filterNot { it.isPodcast }
                                    .map { it.toTrackRow(knownSongDurations) }
                            val primaryArtistNorm =
                                normalizeKeyToken(lead.subtitle?.substringBefore("·")?.substringBefore(","))
                            val matchingTracks =
                                (shelfExtraTracks + inMemorySongsByArtist[primaryArtistNorm].orEmpty())
                                    .distinctBy { it.canonicalKey ?: it.id }
                            val pairedTracks =
                                if (matchingTracks.size >= TRACKLIST_SIZE) {
                                    takeUniqueTracks(matchingTracks, TRACKLIST_SIZE, seenCanonicalKeys, minRequired = TRACKLIST_SIZE)
                                } else {
                                    emptyList()
                                }
                            if (pairedTracks.size == TRACKLIST_SIZE) {
                                val groupId = "${shelfKeySafe}_wide_group"
                                val leadBlock =
                                    HomeBlock.WideCoverCard(
                                        key = "${shelfKeySafe}_wide_lead",
                                        card = lead,
                                        metadataLine = metadataLine,
                                        sectionHeader = header,
                                        spacingAfter = HomeBlockSpacing.INTRA_SECTION,
                                        couplingGroupId = groupId,
                                    )
                                val childBlock =
                                    HomeBlock.GroupedTracklist(
                                        key = "${shelfKeySafe}_wide_tracks",
                                        tracks = pairedTracks.toImmutableItems(),
                                        sectionHeader = null,
                                        spacingAfter = HomeBlockSpacing.SECTION,
                                        couplingGroupId = groupId,
                                    )
                                units +=
                                    HomeMacroUnit(
                                        id = groupId,
                                        primaryFamily = HomeBlockFamily.WIDE_COVER,
                                        visualWeight = VisualWeight.HEAVY,
                                        blocks = listOf(leadBlock, childBlock),
                                    )
                            } else {
                                val leadBlock =
                                    HomeBlock.WideCoverCard(
                                        key = "${shelfKeySafe}_wide_solo",
                                        card = lead,
                                        metadataLine = metadataLine,
                                        sectionHeader = header,
                                    )
                                units +=
                                    HomeMacroUnit(
                                        id = leadBlock.key,
                                        primaryFamily = HomeBlockFamily.WIDE_COVER,
                                        visualWeight = VisualWeight.HEAVY,
                                        blocks = listOf(leadBlock),
                                    )
                            }
                            wideCoverCount++

                            val rest = categoryCards.filterNot { it.id == lead.id }
                            if (rest.size >= 3) {
                                emitHomogeneousMediaUnit(
                                    cards = rest,
                                    keyPrefix = "${shelfKeySafe}_rest",
                                    header = null,
                                    preferBento = bentoCount < 2,
                                    rhythmicIndex = rhythmicIndex++,
                                    seenCanonicalKeys = seenCanonicalKeys,
                                    onBentoUsed = { bentoCount++ },
                                    units = units,
                                )
                            } else {
                                looseAlbums += rest
                            }
                            continue
                        }
                    }

                    if (categoryCards.size >= 3) {
                        emitHomogeneousMediaUnit(
                            cards = categoryCards,
                            keyPrefix = shelfKeySafe,
                            header = header,
                            preferBento = bentoCount < 2 || (rhythmicIndex % 3 == 0),
                            rhythmicIndex = rhythmicIndex++,
                            seenCanonicalKeys = seenCanonicalKeys,
                            onBentoUsed = { bentoCount++ },
                            units = units,
                        )
                    } else if (categoryCards.size == 2) {
                        val picked = takeUniqueCards(categoryCards, 2, seenCanonicalKeys, minRequired = 2)
                        if (picked.size == 2) {
                            val block =
                                HomeBlock.RhythmicGrid(
                                    key = "${shelfKeySafe}_duo",
                                    items = picked.toImmutableItems(),
                                    variant = RhythmicVariant.DUO_1X2,
                                    sectionHeader = header,
                                )
                            units +=
                                HomeMacroUnit(
                                    id = block.key,
                                    primaryFamily = HomeBlockFamily.RHYTHMIC_DUO,
                                    visualWeight = VisualWeight.MEDIUM,
                                    blocks = listOf(block),
                                )
                        }
                    } else {
                        looseAlbums += categoryCards
                    }
                }

                // E) User / Public Playlists -> Homogeneous 3x1 Media, Duo, or Bento (NEVER mixed with Albums)
                HomeItemCategory.USER_OR_PUBLIC_PLAYLIST -> {
                    if (categoryCards.size >= 3) {
                        emitHomogeneousMediaUnit(
                            cards = categoryCards,
                            keyPrefix = "${shelfKeySafe}_pl",
                            header = header ?: HomeSectionHeaderMeta(labels.playlistLabel, shelf.browseId),
                            preferBento = bentoCount < 2 && rhythmicIndex % 3 == 1,
                            rhythmicIndex = rhythmicIndex++,
                            seenCanonicalKeys = seenCanonicalKeys,
                            onBentoUsed = { bentoCount++ },
                            units = units,
                        )
                    } else if (categoryCards.size == 2) {
                        val picked = takeUniqueCards(categoryCards, 2, seenCanonicalKeys, minRequired = 2)
                        if (picked.size == 2) {
                            val block =
                                HomeBlock.RhythmicGrid(
                                    key = "${shelfKeySafe}_pl_duo",
                                    items = picked.toImmutableItems(),
                                    variant = RhythmicVariant.DUO_1X2,
                                    sectionHeader = header,
                                )
                            units +=
                                HomeMacroUnit(
                                    id = block.key,
                                    primaryFamily = HomeBlockFamily.RHYTHMIC_DUO,
                                    visualWeight = VisualWeight.MEDIUM,
                                    blocks = listOf(block),
                                )
                        }
                    } else {
                        looseUserPlaylists += categoryCards
                    }
                }

                else -> Unit
            }
            }
            if (units.size == unitsBeforeShelf && songRows.isNotEmpty()) {
                looseSongs += songRows
            }
        }

        // 5. Algo engine sections (Discoveries, Rotation, Moment leftovers) -> GroupedTracklist (3 tracks)
        for (algoSection in input.algoSections) {
            val sectionKey = "algo_${algoSection.kind.name}"
            if (!seenShelfKeys.add(sectionKey)) continue
            val sectionTitle =
                when (algoSection.kind) {
                    AlgoHomeSection.Kind.MOMENT -> labels.forYouLabel
                    AlgoHomeSection.Kind.DISCOVERIES -> labels.discoveriesLabel
                    AlgoHomeSection.Kind.ROTATION -> labels.rotationLabel
                }
            val queue = algoSection.songs.toImmutableItems()
            val rows =
                algoSection.songs.map { meta ->
                    meta.toTrackRow(queue = queue, queueTitle = sectionTitle)
                }
            val picked = takeUniqueTracks(rows, TRACKLIST_SIZE, seenCanonicalKeys, minRequired = TRACKLIST_SIZE)
            if (picked.size == TRACKLIST_SIZE) {
                val block =
                    HomeBlock.GroupedTracklist(
                        key = "${batchPrefix}algo_${algoSection.kind.name.lowercase(Locale.ROOT)}",
                        tracks = picked.toImmutableItems(),
                        sectionHeader = HomeSectionHeaderMeta(sectionTitle),
                    )
                units +=
                    HomeMacroUnit(
                        id = block.key,
                        primaryFamily = HomeBlockFamily.TRACKLIST,
                        visualWeight = VisualWeight.LIGHT,
                        blocks = listOf(block),
                    )
            }
        }

        // 6. Forgotten favourites -> GroupedTracklist if not already consumed
        if (input.forgottenFavorites.size >= TRACKLIST_SIZE && seenShelfKeys.add("forgotten_favorites")) {
            val rows = input.forgottenFavorites.map { it.toTrackRow() }
            val picked = takeUniqueTracks(rows, TRACKLIST_SIZE, seenCanonicalKeys, minRequired = TRACKLIST_SIZE)
            if (picked.size == TRACKLIST_SIZE) {
                val block =
                    HomeBlock.GroupedTracklist(
                        key = "${batchPrefix}forgotten_tracks",
                        tracks = picked.toImmutableItems(),
                        sectionHeader = HomeSectionHeaderMeta(labels.forgottenLabel),
                    )
                units +=
                    HomeMacroUnit(
                        id = block.key,
                        primaryFamily = HomeBlockFamily.TRACKLIST,
                        visualWeight = VisualWeight.LIGHT,
                        blocks = listOf(block),
                    )
            }
        }

        // 7. Community featured playlist (discovery tail — never pinned ahead of personalized shelves)
        buildCommunityFeaturedUnit(
            input = input,
            seenCanonicalKeys = seenCanonicalKeys,
            seenShelfKeys = seenShelfKeys,
            labels = labels,
            batchPrefix = batchPrefix,
            slot0AdjacentKeys = slot0AdjacentKeys,
            knownSongDurations = knownSongDurations,
        )?.let { units += it }

        // 8. Loose song leftovers -> GroupedTracklist
        if (looseSongs.size >= TRACKLIST_SIZE) {
            val picked = takeUniqueTracks(looseSongs, TRACKLIST_SIZE, seenCanonicalKeys, minRequired = TRACKLIST_SIZE)
            if (picked.size == TRACKLIST_SIZE) {
                val block =
                    HomeBlock.GroupedTracklist(
                        key = "${batchPrefix}loose_tracks",
                        tracks = picked.toImmutableItems(),
                        sectionHeader = HomeSectionHeaderMeta(labels.songsLabel),
                    )
                units +=
                    HomeMacroUnit(
                        id = block.key,
                        primaryFamily = HomeBlockFamily.TRACKLIST,
                        visualWeight = VisualWeight.LIGHT,
                        blocks = listOf(block),
                    )
            }
        }

        // 8. Homogeneous loose leftovers (Albums separate from Public Playlists)
        emitLooseHomogeneousDuo(looseAlbums, "${batchPrefix}loose_alb", seenCanonicalKeys, units)
        emitLooseHomogeneousDuo(looseUserPlaylists, "${batchPrefix}loose_pl", seenCanonicalKeys, units)

        // 9. Podcasts integrated into main feed when separatePodcasts == false
        if (!input.separatePodcasts) {
            buildPodcastUnits(
                shelves = input.rawPodcastShelves,
                seenCanonicalKeys = seenCanonicalKeys,
                seenShelfKeys = seenShelfKeys,
                labels = labels,
                batchPrefix = batchPrefix,
                maxUnits = 1,
            ).forEach { units += it }
        }

        return BuiltBatch(
            slot0 = slot0Block,
            units = units,
            consumedFavorites = consumedFavorites,
            consumedUpcoming = consumedUpcoming,
            usedThreeByTwoPersonalMix = usedThreeByTwoMix,
        )
    }

    internal data class BuiltBatch(
        val slot0: HomeBlock.QuickAccessRow?,
        val units: List<HomeMacroUnit>,
        val consumedFavorites: Boolean,
        val consumedUpcoming: Boolean,
        val usedThreeByTwoPersonalMix: Boolean,
    )

    private fun emitLooseHomogeneousDuo(
        pool: List<HomeCardModel>,
        keyPrefix: String,
        seenCanonicalKeys: MutableSet<String>,
        units: MutableList<HomeMacroUnit>,
    ) {
        if (pool.isEmpty()) return
        val picked = takeUniqueCards(pool, 2, seenCanonicalKeys)
        if (picked.size == 2) {
            val block =
                HomeBlock.RhythmicGrid(
                    key = "${keyPrefix}_duo",
                    items = picked.toImmutableItems(),
                    variant = RhythmicVariant.DUO_1X2,
                )
            units +=
                HomeMacroUnit(
                    id = block.key,
                    primaryFamily = HomeBlockFamily.RHYTHMIC_DUO,
                    visualWeight = VisualWeight.MEDIUM,
                    blocks = listOf(block),
                )
        } else if (picked.size == 1 && units.isEmpty()) {
            val block =
                HomeBlock.RhythmicGrid(
                    key = "${keyPrefix}_solo",
                    items = picked.toImmutableItems(),
                    variant = RhythmicVariant.SOLO_1X1,
                )
            units +=
                HomeMacroUnit(
                    id = block.key,
                    primaryFamily = HomeBlockFamily.RHYTHMIC_SOLO,
                    visualWeight = VisualWeight.MEDIUM,
                    blocks = listOf(block),
                )
        }
    }

    private fun buildPodcastOnlyBatch(
        input: HomeCompositionInput,
        seenCanonicalKeys: MutableSet<String>,
        seenShelfKeys: MutableSet<String>,
        batchPrefix: String,
    ): BuiltBatch {
        val units =
            buildPodcastUnits(
                shelves = input.rawPodcastShelves,
                seenCanonicalKeys = seenCanonicalKeys,
                seenShelfKeys = seenShelfKeys,
                labels = input.labels,
                batchPrefix = batchPrefix,
                maxUnits = Int.MAX_VALUE,
            )
        return BuiltBatch(
            slot0 = null,
            units = units,
            consumedFavorites = false,
            consumedUpcoming = false,
            usedThreeByTwoPersonalMix = false,
        )
    }

    private fun buildPodcastUnits(
        shelves: List<HomeShelf>,
        seenCanonicalKeys: MutableSet<String>,
        seenShelfKeys: MutableSet<String>,
        labels: HomeComposerLabels,
        batchPrefix: String,
        maxUnits: Int,
    ): List<HomeMacroUnit> {
        if (shelves.isEmpty() || maxUnits <= 0) return emptyList()
        val units = mutableListOf<HomeMacroUnit>()
        for ((idx, shelf) in shelves.withIndex()) {
            if (units.size >= maxUnits) break
            if (!seenShelfKeys.add(shelf.key)) continue
            val cards =
                shelf.items
                    .mapNotNull { it.toHomeCard(labels, isStrictReleaseShelf = false, currentYear = 0) }
                    .map {
                        it.copy(
                            kind = MediaCardKind.Podcast,
                            category = HomeItemCategory.PODCAST,
                            isPodcast = true,
                            hasBakedArtworkTitle = false,
                            canonicalKey = canonicalPodcastKey(it.title) ?: it.canonicalKey,
                        )
                    }
            if (cards.isEmpty()) continue
            val header = shelf.title?.takeIf { it.isNotBlank() }?.let { HomeSectionHeaderMeta(it, shelf.browseId) }
                ?: HomeSectionHeaderMeta(labels.podcastsLabel, shelf.browseId)
            val keyPrefix = "${batchPrefix}pod_${idx}_${shelf.key.hashCode().toUInt()}"

            if (cards.size >= 4) {
                val lead = takeUniqueCards(cards, 1, seenCanonicalKeys).firstOrNull()
                val grid = takeUniqueCards(cards.drop(1), 3, seenCanonicalKeys)
                if (lead != null && grid.size >= 3) {
                    val groupId = "${keyPrefix}_group"
                    val leadBlock =
                        HomeBlock.WideBleedCard(
                            key = "${keyPrefix}_lead",
                            card = lead,
                            kicker = null,
                            description = lead.description ?: lead.subtitle,
                            isPodcast = true,
                            suppressKickerWhenSectionTitled = false,
                            sectionHeader = header,
                            spacingAfter = HomeBlockSpacing.INTRA_SECTION,
                            couplingGroupId = groupId,
                        )
                    val childBlock =
                        HomeBlock.ThreeColGrid(
                            key = "${keyPrefix}_grid",
                            items = grid.take(3).toImmutableItems(),
                            variant = ThreeColVariant.PODCASTS,
                            sectionHeader = null,
                            spacingAfter = HomeBlockSpacing.SECTION,
                            couplingGroupId = groupId,
                        )
                    units +=
                        HomeMacroUnit(
                            id = groupId,
                            primaryFamily = HomeBlockFamily.THREE_COL_PODCASTS,
                            visualWeight = VisualWeight.HEAVY,
                            blocks = listOf(leadBlock, childBlock),
                        )
                    continue
                }
            }

            val grid = takeUniqueCards(cards, 3, seenCanonicalKeys)
            if (grid.size >= 3) {
                val block =
                    HomeBlock.ThreeColGrid(
                        key = "${keyPrefix}_grid",
                        items = grid.take(3).toImmutableItems(),
                        variant = ThreeColVariant.PODCASTS,
                        sectionHeader = header,
                    )
                units +=
                    HomeMacroUnit(
                        id = block.key,
                        primaryFamily = HomeBlockFamily.THREE_COL_PODCASTS,
                        visualWeight = VisualWeight.MEDIUM,
                        blocks = listOf(block),
                    )
            } else if (grid.isNotEmpty()) {
                val lead = grid.first()
                val block =
                    HomeBlock.WideBleedCard(
                        key = "${keyPrefix}_solo",
                        card = lead,
                        kicker = null,
                        description = lead.description ?: lead.subtitle,
                        isPodcast = true,
                        suppressKickerWhenSectionTitled = false,
                        sectionHeader = header,
                    )
                units +=
                    HomeMacroUnit(
                        id = block.key,
                        primaryFamily = HomeBlockFamily.WIDE_BLEED,
                        visualWeight = VisualWeight.MEDIUM,
                        blocks = listOf(block),
                    )
            }
        }
        return units
    }

    /**
     * Slot 0 ("For You" Quick Access): strictly conditional on personal listening history
     * (hidden on Cold Start).
     *
     * Uses [ForYouQuickAccessComposer] over a heterogeneous pool of high-affinity songs, albums,
     * and playlists/mixes with impression decay, artist-diversity guardrails, and session-seed
     * rotation so the 3 tiles vary dynamically across refreshes and times of day instead of staying
     * locked to a fixed `(Song, Album, Playlist)` triad.
     */
    private fun buildQuickAccessRow(
        input: HomeCompositionInput,
        seenCanonicalKeys: MutableSet<String>,
        labels: HomeComposerLabels,
    ): HomeBlock.QuickAccessRow? {
        val candidates = mutableListOf<ForYouCandidate>()
        var personalHistoryCandidates = 0

        fun addCandidate(
            card: HomeCardModel,
            baseAffinity: Double,
            explicitArtist: String? = null,
            countsAsPersonalHistory: Boolean = true,
        ) {
            if (card.kind == MediaCardKind.Artist || card.kind == MediaCardKind.Podcast || card.isPodcast) return
            val key = card.canonicalKey ?: card.id
            if (key in seenCanonicalKeys) return
            if (countsAsPersonalHistory) personalHistoryCandidates++
            candidates +=
                ForYouCandidate(
                    card = card,
                    baseAffinity = baseAffinity,
                    artistKey = ForYouQuickAccessComposer.extractArtistKey(card.subtitle, explicitArtist),
                )
        }

        // Priority tiers: speedDial & keepListening -> algo MOMENT/DISCOVERIES/ROTATION -> local albums & playlists -> quickPicks/forgotten
        input.speedDialItems.filterNot { it.hasBlockedArtist() }.forEachIndexed { idx, item ->
            addCandidate(item.toHomeCard(labels), baseAffinity = (0.94 - idx * 0.015).coerceAtLeast(0.75), explicitArtist = item.primaryArtistName())
        }
        input.keepListening.filterNot { it.hasBlockedArtist() }.forEachIndexed { idx, item ->
            addCandidate(item.toHomeCard(labels), baseAffinity = (0.90 - idx * 0.012).coerceAtLeast(0.70), explicitArtist = item.primaryArtistName())
        }
        input.algoSections.forEach { section ->
            val tierBase =
                when (section.kind) {
                    AlgoHomeSection.Kind.MOMENT -> 0.89
                    AlgoHomeSection.Kind.DISCOVERIES -> 0.78
                    AlgoHomeSection.Kind.ROTATION -> 0.80
                }
            val queue = section.songs.toImmutableItems()
            val queueTitle =
                when (section.kind) {
                    AlgoHomeSection.Kind.MOMENT -> labels.forYouLabel
                    AlgoHomeSection.Kind.DISCOVERIES -> labels.discoveriesLabel
                    AlgoHomeSection.Kind.ROTATION -> labels.rotationLabel
                }
            section.songs.take(8).forEachIndexed { idx, meta ->
                addCandidate(
                    card = meta.toHomeCard(queue, queueTitle),
                    baseAffinity = (tierBase - idx * 0.015).coerceAtLeast(0.60),
                    explicitArtist = meta.artists.firstOrNull()?.name,
                )
            }
        }
        input.localQuickAccessExtras.filterNot { it.hasBlockedArtist() }.forEachIndexed { idx, item ->
            addCandidate(item.toHomeCard(labels), baseAffinity = (0.85 - idx * 0.012).coerceAtLeast(0.65), explicitArtist = item.primaryArtistName())
        }
        input.quickPicks.filterNot { it.hasBlockedArtist() }.forEachIndexed { idx, song ->
            addCandidate(song.toHomeCard(labels), baseAffinity = (0.82 - idx * 0.01).coerceAtLeast(0.62), explicitArtist = song.artists.firstOrNull()?.name)
        }
        input.forgottenFavorites.filterNot { it.hasBlockedArtist() }.forEachIndexed { idx, song ->
            addCandidate(song.toHomeCard(labels), baseAffinity = (0.78 - idx * 0.01).coerceAtLeast(0.58), explicitArtist = song.artists.firstOrNull()?.name)
        }

        // Strict Cold Start guard: require at least 3 personal history/library items before surfacing Slot 0
        if (personalHistoryCandidates < 3) return null

        // Enrich the rotation pool with high-affinity personal mixes & relevant albums from blended shelves
        // (Spotify Daily Mix / Discover Weekly / YTM personal mixes) once personal history is verified.
        input.blendedShelves.take(6).forEach { shelf ->
            val shelfScore = input.shelfScores[shelf.key] ?: 0.0
            if (!shelf.isPersonalMixShelf && shelfScore < 0.15) return@forEach
            val isReleaseShelf = isStrictNewReleaseShelfTitle(shelf.title)
            shelf.items.take(4).forEachIndexed { idx, shelfItem ->
                val card = shelfItem.toHomeCard(labels, isReleaseShelf, input.currentYear) ?: return@forEachIndexed
                if (card.category == HomeItemCategory.EDITORIAL_PLAYLIST) return@forEachIndexed
                val affinity =
                    if (shelf.isPersonalMixShelf) {
                        (0.84 - idx * 0.02).coerceAtLeast(0.68)
                    } else {
                        (0.72 + shelfScore.coerceIn(0.0, 0.20) - idx * 0.02).coerceAtLeast(0.60)
                    }
                addCandidate(
                    card = card.copy(tasteScore = shelfScore),
                    baseAffinity = affinity,
                    countsAsPersonalHistory = false,
                )
            }
        }

        val effectiveSeed =
            if (input.sessionSeed != 0L) {
                input.sessionSeed
            } else {
                input.sessionId.hashCode().toLong()
            }
        val picked =
            ForYouQuickAccessComposer.compose(
                candidates = candidates,
                exposure = input.forYouExposure,
                nowMs = input.nowMs,
                sessionSeed = effectiveSeed,
                seenCanonicalKeys = seenCanonicalKeys,
            )
        if (picked.size < 3) return null

        picked.forEach { card ->
            card.canonicalKey?.let { seenCanonicalKeys.add(it) }
        }
        return HomeBlock.QuickAccessRow(
            key = "slot0_quick_access",
            items = picked.toImmutableItems(),
            spacingAfter = HomeBlockSpacing.SECTION,
        )
    }

    private fun LocalItem.primaryArtistName(): String? =
        when (this) {
            is Song -> artists.firstOrNull()?.name
            is Album -> artists.firstOrNull()?.name
            is Artist -> title
            is Playlist -> null
        }

    private fun buildCommunityFeaturedUnit(
        input: HomeCompositionInput,
        seenCanonicalKeys: MutableSet<String>,
        seenShelfKeys: MutableSet<String>,
        labels: HomeComposerLabels,
        batchPrefix: String,
        slot0AdjacentKeys: Set<String> = emptySet(),
        knownSongDurations: Map<String, Int> = emptyMap(),
    ): HomeMacroUnit? {
        val section = input.communitySection ?: return null
        val communityShelfKey = "community_featured_section"
        if (communityShelfKey in seenShelfKeys) return null
        val ignoreThreshold = input.ignoreCooldownThreshold.coerceAtLeast(1)

        fun ignoredCountFor(card: HomePage.Section.FeaturedCard): Int {
            if (input.ignoredItemCounts.isEmpty()) return 0
            val browseKey =
                card.endpoint?.browseId?.removePrefix("VL")?.takeIf { it.isNotBlank() }?.let { "browse:$it" }
            val titleKey = canonicalPlaylistKey(card.title)
            val browseIgnored = browseKey?.let { input.ignoredItemCounts[it] } ?: 0
            val titleIgnored = titleKey?.let { input.ignoredItemCounts[it] } ?: 0
            return maxOf(browseIgnored, titleIgnored)
        }

        // Exclude baked-text editorial "Hits" banners, generic seasonal/holiday compilations,
        // and cards the listener has repeatedly scrolled past without opening.
        val eligibleFeatured =
            section.featuredCards
                .filter { card ->
                    !card.thumbnail.isNullOrBlank() &&
                        EDITORIAL_PLAYLIST_KEYWORDS.none { it in card.title.lowercase(Locale.ROOT) } &&
                        !app.vibra.home.HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(card.title) &&
                        ignoredCountFor(card) < ignoreThreshold
                }.sortedWith(
                    compareBy<HomePage.Section.FeaturedCard>(
                        { card -> ignoredCountFor(card) },
                        { card ->
                            val canon = canonicalPlaylistKey(card.title)
                            val browseId = card.endpoint?.browseId
                            val titleNorm = normalizeKeyToken(card.title)
                            val collidesSlot0 =
                                (canon != null && canon in slot0AdjacentKeys) ||
                                    (browseId != null && "id:$browseId" in slot0AdjacentKeys) ||
                                    "id:${card.id}" in slot0AdjacentKeys ||
                                    (titleNorm.isNotEmpty() && "media:$titleNorm|" in slot0AdjacentKeys)
                            if (collidesSlot0) 1 else 0
                        },
                        { card ->
                            if (input.sessionSeed == 0L) 0 else ((card.id.hashCode().toLong() xor input.sessionSeed).hashCode())
                        },
                    ),
                )
        val featured = eligibleFeatured.firstOrNull() ?: return null
        val target =
            featured.endpoint?.browseId?.let { browseId ->
                HomeItemTarget.Browse(browseId = browseId, playEndpoint = featured.playEndpoint)
            } ?: return null

        val leadCard =
            HomeCardModel(
                id = "feat_${featured.id}",
                title = featured.title,
                subtitle = featured.subtitle,
                artworkUrl = featured.thumbnail,
                kind = MediaCardKind.Playlist,
                category = HomeItemCategory.USER_OR_PUBLIC_PLAYLIST,
                target = target,
                canonicalKey = canonicalPlaylistKey(featured.title),
            )
        val canon = leadCard.canonicalKey
        if (canon != null && !seenCanonicalKeys.add(canon)) return null
        seenShelfKeys.add(communityShelfKey)

        val songsById =
            section.items
                .filterIsInstance<SongItem>()
                .filterNot { it.isPodcast }
                .associateBy { it.id }
        val cardTracks =
            featured.itemIds
                .mapNotNull { songsById[it] }
                .ifEmpty { section.items.filterIsInstance<SongItem>().filterNot { it.isPodcast } }
                .map { it.toTrackRow(knownSongDurations) }

        val header = section.title.takeIf { it.isNotBlank() }?.let { HomeSectionHeaderMeta(it, section.endpoint?.browseId) }
        val metaLine = buildWideCoverMetadata(leadCard, labels)
        val pickedTracks =
            if (cardTracks.size >= TRACKLIST_SIZE) {
                takeUniqueTracks(cardTracks, TRACKLIST_SIZE, seenCanonicalKeys)
            } else {
                emptyList()
            }

        return if (pickedTracks.size == TRACKLIST_SIZE) {
            val groupId = "${batchPrefix}comm_${featured.id}_group"
            val leadBlock =
                HomeBlock.WideCoverCard(
                    key = "${batchPrefix}comm_${featured.id}_lead",
                    card = leadCard,
                    metadataLine = metaLine,
                    sectionHeader = header,
                    spacingAfter = HomeBlockSpacing.INTRA_SECTION,
                    couplingGroupId = groupId,
                )
            val childBlock =
                HomeBlock.GroupedTracklist(
                    key = "${batchPrefix}comm_${featured.id}_tracks",
                    tracks = pickedTracks.toImmutableItems(),
                    sectionHeader = null,
                    spacingAfter = HomeBlockSpacing.SECTION,
                    couplingGroupId = groupId,
                )
            HomeMacroUnit(
                id = groupId,
                primaryFamily = HomeBlockFamily.WIDE_COVER,
                visualWeight = VisualWeight.HEAVY,
                blocks = listOf(leadBlock, childBlock),
            )
        } else {
            val leadBlock =
                HomeBlock.WideCoverCard(
                    key = "${batchPrefix}comm_${featured.id}_solo",
                    card = leadCard,
                    metadataLine = metaLine,
                    sectionHeader = header,
                )
            HomeMacroUnit(
                id = leadBlock.key,
                primaryFamily = HomeBlockFamily.WIDE_COVER,
                visualWeight = VisualWeight.HEAVY,
                blocks = listOf(leadBlock),
            )
        }
    }

    private fun buildFavoritesUnit(
        bundle: HomeFavoritePlaylistBundle?,
        seenCanonicalKeys: MutableSet<String>,
        labels: HomeComposerLabels,
        batchPrefix: String,
        slot0AdjacentKeys: Set<String> = emptySet(),
    ): HomeMacroUnit? {
        if (bundle == null || bundle.tracks.size < TRACKLIST_SIZE) return null
        val coverUrl = bundle.artworkUrl ?: bundle.tracks.firstOrNull()?.thumbnailUrl
        val leadCard =
            HomeCardModel(
                id = "fav_${bundle.id}",
                title = bundle.title,
                subtitle = null,
                artworkUrl = coverUrl,
                kind = MediaCardKind.Playlist,
                category = HomeItemCategory.USER_OR_PUBLIC_PLAYLIST,
                target = bundle.target,
                canonicalKey = bundle.canonicalKey ?: canonicalPlaylistKey(bundle.title),
            )
        // Never duplicate the exact same local playlist / Liked Songs already surfaced in Quick Access Slot 0.
        val leadCanon = leadCard.canonicalKey
        if ((leadCanon != null && leadCanon in seenCanonicalKeys) || leadCard.collidesWithAny(slot0AdjacentKeys)) {
            return null
        }

        val rows = bundle.tracks.map { it.toTrackRow() }
        val pickedTracks = takeUniqueTracks(rows, TRACKLIST_SIZE, seenCanonicalKeys)
        if (pickedTracks.size < TRACKLIST_SIZE) return null

        leadCanon?.let { seenCanonicalKeys.add(it) }

        val groupId = "${batchPrefix}fav_${bundle.id}_group"
        val leadBlock =
            HomeBlock.WideBleedCard(
                key = "${batchPrefix}fav_${bundle.id}_lead",
                card = leadCard,
                kicker = labels.yourFavouritesKicker,
                description = null,
                isPodcast = false,
                suppressKickerWhenSectionTitled = true,
                sectionHeader = HomeSectionHeaderMeta(labels.yourFavouritesKicker),
                spacingAfter = HomeBlockSpacing.INTRA_SECTION,
                couplingGroupId = groupId,
            )
        val childBlock =
            HomeBlock.GroupedTracklist(
                key = "${batchPrefix}fav_${bundle.id}_tracks",
                tracks = pickedTracks.toImmutableItems(),
                sectionHeader = null,
                spacingAfter = HomeBlockSpacing.SECTION,
                couplingGroupId = groupId,
            )
        return HomeMacroUnit(
            id = groupId,
            primaryFamily = HomeBlockFamily.WIDE_BLEED,
            visualWeight = VisualWeight.HEAVY,
            blocks = listOf(leadBlock, childBlock),
        )
    }

    /**
     * Emits a homogeneous non-editorial media unit (`BentoOnePlusTwo`, `RhythmicGrid` `2×2`/`1×2`,
     * or `3×1` square `ThreeColVariant.MEDIA`). Never emits `3×2` or `3×4`.
     */
    private fun emitHomogeneousMediaUnit(
        cards: List<HomeCardModel>,
        keyPrefix: String,
        header: HomeSectionHeaderMeta?,
        preferBento: Boolean,
        rhythmicIndex: Int,
        seenCanonicalKeys: MutableSet<String>,
        onBentoUsed: () -> Unit,
        units: MutableList<HomeMacroUnit>,
    ) {
        when {
            preferBento && cards.size >= 3 -> {
                val picked = takeUniqueCards(cards, 3, seenCanonicalKeys, minRequired = 3)
                if (picked.size == 3) {
                    onBentoUsed()
                    val block =
                        HomeBlock.BentoOnePlusTwo(
                            key = "${keyPrefix}_bento",
                            lead = picked[0],
                            secondaryTop = picked[1],
                            secondaryBottom = picked[2],
                            sectionHeader = header,
                        )
                    units +=
                        HomeMacroUnit(
                            id = block.key,
                            primaryFamily = HomeBlockFamily.BENTO_ONE_PLUS_TWO,
                            visualWeight = VisualWeight.HEAVY,
                            blocks = listOf(block),
                        )
                }
            }

            rhythmicIndex % 4 == 2 && cards.size >= 4 -> {
                val picked = takeUniqueCards(cards, 4, seenCanonicalKeys, minRequired = 4)
                if (picked.size == 4) {
                    val block =
                        HomeBlock.RhythmicGrid(
                            key = "${keyPrefix}_quad",
                            items = picked.toImmutableItems(),
                            variant = RhythmicVariant.QUAD_2X2,
                            sectionHeader = header,
                        )
                    units +=
                        HomeMacroUnit(
                            id = block.key,
                            primaryFamily = HomeBlockFamily.RHYTHMIC_QUAD,
                            visualWeight = VisualWeight.HEAVY,
                            blocks = listOf(block),
                        )
                }
            }

            rhythmicIndex % 4 == 3 && cards.size >= 2 -> {
                val picked = takeUniqueCards(cards, 2, seenCanonicalKeys, minRequired = 2)
                if (picked.size == 2) {
                    val block =
                        HomeBlock.RhythmicGrid(
                            key = "${keyPrefix}_duo",
                            items = picked.toImmutableItems(),
                            variant = RhythmicVariant.DUO_1X2,
                            sectionHeader = header,
                        )
                    units +=
                        HomeMacroUnit(
                            id = block.key,
                            primaryFamily = HomeBlockFamily.RHYTHMIC_DUO,
                            visualWeight = VisualWeight.MEDIUM,
                            blocks = listOf(block),
                        )
                }
            }

            else -> {
                val picked = takeUniqueCards(cards, 3, seenCanonicalKeys, minRequired = 3)
                if (picked.size == 3) {
                    val block =
                        HomeBlock.ThreeColGrid(
                            key = "${keyPrefix}_media",
                            items = picked.toImmutableItems(),
                            variant = ThreeColVariant.MEDIA,
                            sectionHeader = header,
                        )
                    units +=
                        HomeMacroUnit(
                            id = block.key,
                            primaryFamily = HomeBlockFamily.THREE_COL_MEDIA,
                            visualWeight = VisualWeight.MEDIUM,
                            blocks = listOf(block),
                        )
                }
            }
        }
    }

    /**
     * Viewport-Height Cooldown arranger with strict Anti-Spam guarantee:
     * - Tracks cumulative vertical distance in `.dp` since the last emission of each [HomeBlockFamily].
     * - Heavy families require `>= 1150 dp` (~1.5× viewport) between occurrences; compact families
     *   require `>= 780 dp` (~1.0× viewport).
     * - NEVER emits two [HomeBlock.ThreeColGrid] blocks (of ANY variant) consecutively.
     * - NEVER emits two [VisualWeight.HEAVY] units consecutively.
     * - **Anti-Spam Rule (CRITICAL)**: if all remaining candidates violate cooldown or consecutive
     *   3-column rules, they are **discarded / held in reserve** instead of forced back-to-back.
     */
    internal fun arrangeUnitsWithViewportCooldown(
        units: List<HomeMacroUnit>,
        initialCumulativeDp: Float = 0f,
        initialLastSeenDp: Map<HomeBlockFamily, Float> = emptyMap(),
        initialLastEndDp: Map<HomeBlockFamily, Float> = emptyMap(),
        initialLastWasThreeCol: Boolean = false,
        initialLastWeight: VisualWeight? = null,
        initialLastPrimaryFamily: HomeBlockFamily? = null,
        avoidAdjacentLeadKeys: Set<String> = emptySet(),
    ): ArrangedUnits {
        if (units.isEmpty()) {
            return ArrangedUnits(
                ordered = emptyList(),
                cumulativeDp = initialCumulativeDp,
                lastSeenDp = initialLastSeenDp.toMap(),
                lastEndDp = initialLastEndDp.toMap(),
                lastWasThreeCol = initialLastWasThreeCol,
                lastWeight = initialLastWeight,
                lastPrimaryFamily = initialLastPrimaryFamily,
            )
        }

        val remaining = units.toMutableList()
        val ordered = ArrayList<HomeMacroUnit>(units.size)
        val lastSeenDp = HashMap(initialLastSeenDp)
        val lastEndDp = HashMap(initialLastEndDp)
        var cursorDp = initialCumulativeDp
        var lastWasThreeCol = initialLastWasThreeCol
        var lastWeight = initialLastWeight
        var lastPrimaryFamily = initialLastPrimaryFamily

        fun respectsCooldown(unit: HomeMacroUnit): Boolean {
            val prevDp = lastSeenDp[unit.primaryFamily] ?: return true
            return (cursorDp - prevDp) >= minCooldownDpFor(unit.primaryFamily)
        }

        fun violatesThreeColAdjacency(unit: HomeMacroUnit): Boolean =
            lastWasThreeCol && unit.startsWithThreeCol

        fun collidesWithSlot0WideLead(unit: HomeMacroUnit): Boolean {
            if (ordered.isNotEmpty() || avoidAdjacentLeadKeys.isEmpty()) return false
            val leadCard =
                when (val first = unit.blocks.firstOrNull()) {
                    is HomeBlock.WideCoverCard -> first.card
                    is HomeBlock.WideBleedCard -> first.card
                    else -> null
                } ?: return false
            return leadCard.collidesWithAny(avoidAdjacentLeadKeys)
        }

        fun netGapSinceEnd(unit: HomeMacroUnit): Float {
            val prevEnd = lastEndDp[unit.primaryFamily] ?: return Float.MAX_VALUE
            return cursorDp - prevEnd
        }

        while (remaining.isNotEmpty()) {
            val avoidHeavy = lastWeight == VisualWeight.HEAVY

            // Pass 1a: respects full viewport cooldown, no consecutive 3-col, avoids consecutive HEAVY,
            // AND avoids placing a Wide Card colliding with Slot 0 Quick Access immediately beneath it.
            var pickIdx =
                remaining.indices.firstOrNull { idx ->
                    val u = remaining[idx]
                    respectsCooldown(u) &&
                        !violatesThreeColAdjacency(u) &&
                        (!avoidHeavy || u.visualWeight != VisualWeight.HEAVY) &&
                        !collidesWithSlot0WideLead(u)
                }

            // Pass 1b: fallback if every eligible first unit collides with Slot 0
            if (pickIdx == null) {
                pickIdx =
                    remaining.indices.firstOrNull { idx ->
                        val u = remaining[idx]
                        respectsCooldown(u) &&
                            !violatesThreeColAdjacency(u) &&
                            (!avoidHeavy || u.visualWeight != VisualWeight.HEAVY)
                    }
            }

            // Pass 2: respects full viewport cooldown and no consecutive 3-col (even if HEAVY, only when
            // no lighter non-violating unit exists in the remaining pool)
            if (pickIdx == null) {
                pickIdx =
                    remaining.indices.firstOrNull { idx ->
                        val u = remaining[idx]
                        respectsCooldown(u) && !violatesThreeColAdjacency(u)
                    }
            }

            // Pass 3a (Anti-Deadlock Graceful Relaxation, preferring non-HEAVY):
            // Prevents multi-page Home feeds from stalling when all diverse families were seen once,
            // while strictly banning back-to-back identical families, consecutive 3-col grids, and
            // requiring a real net gap >= RELAXED_FAMILY_GAP_DP after the previous block's end.
            if (pickIdx == null) {
                pickIdx =
                    remaining.indices
                        .filter { idx ->
                            val u = remaining[idx]
                            u.primaryFamily != lastPrimaryFamily &&
                                !violatesThreeColAdjacency(u) &&
                                (!avoidHeavy || u.visualWeight != VisualWeight.HEAVY) &&
                                netGapSinceEnd(u) >= RELAXED_FAMILY_GAP_DP
                        }.maxByOrNull { idx -> netGapSinceEnd(remaining[idx]) }
            }

            // Pass 3b (Anti-Deadlock Graceful Relaxation allowing HEAVY only if no lighter diverse unit exists)
            if (pickIdx == null) {
                pickIdx =
                    remaining.indices
                        .filter { idx ->
                            val u = remaining[idx]
                            u.primaryFamily != lastPrimaryFamily &&
                                !violatesThreeColAdjacency(u) &&
                                netGapSinceEnd(u) >= RELAXED_FAMILY_GAP_DP
                        }.maxByOrNull { idx -> netGapSinceEnd(remaining[idx]) }
            }

            // Anti-spam rule: if EVERY remaining unit still violates adjacency/gap rules (e.g. 5 artist shelves),
            // STOP instead of forcing repetitive clustering!
            if (pickIdx == null) break

            val chosen = remaining.removeAt(pickIdx)
            ordered += chosen
            val endDp = cursorDp + chosen.estimatedHeightDp
            // Record emission start & end positions for the primary family AND any secondary block families
            lastSeenDp[chosen.primaryFamily] = cursorDp
            lastEndDp[chosen.primaryFamily] = endDp
            chosen.blocks.forEach { b ->
                if (b.family != chosen.primaryFamily) {
                    lastSeenDp[b.family] = cursorDp
                    lastEndDp[b.family] = endDp
                }
            }
            cursorDp = endDp
            lastWasThreeCol = chosen.endsWithThreeCol
            lastWeight = chosen.visualWeight
            lastPrimaryFamily = chosen.primaryFamily
        }

        return ArrangedUnits(
            ordered = ordered,
            deferred = remaining.toList(),
            cumulativeDp = cursorDp,
            lastSeenDp = lastSeenDp,
            lastEndDp = lastEndDp,
            lastWasThreeCol = lastWasThreeCol,
            lastWeight = lastWeight,
            lastPrimaryFamily = lastPrimaryFamily,
        )
    }

    internal data class ArrangedUnits(
        val ordered: List<HomeMacroUnit>,
        val deferred: List<HomeMacroUnit> = emptyList(),
        val cumulativeDp: Float,
        val lastSeenDp: Map<HomeBlockFamily, Float>,
        val lastEndDp: Map<HomeBlockFamily, Float> = emptyMap(),
        val lastWasThreeCol: Boolean,
        val lastWeight: VisualWeight?,
        val lastPrimaryFamily: HomeBlockFamily? = null,
    )

    /** Flattens ordered units into flat [HomeBlock] items with explicit [HomeBlockSpacing]. */
    internal fun flattenWithSpacing(
        slot0: HomeBlock.QuickAccessRow?,
        orderedUnits: List<HomeMacroUnit>,
    ): List<HomeBlock> {
        val flat = ArrayList<HomeBlock>(orderedUnits.sumOf { it.blocks.size } + if (slot0 != null) 1 else 0)
        if (slot0 != null) {
            flat += slot0.copy(spacingAfter = HomeBlockSpacing.SECTION)
        }
        for (unit in orderedUnits) {
            unit.blocks.forEachIndexed { idx, block ->
                val isInternalCoupled = idx < unit.blocks.lastIndex
                flat +=
                    block.withSpacing(
                        if (isInternalCoupled) HomeBlockSpacing.INTRA_SECTION else HomeBlockSpacing.SECTION,
                    )
            }
        }
        if (flat.isNotEmpty()) {
            val lastIdx = flat.lastIndex
            flat[lastIdx] = flat[lastIdx].withSpacing(HomeBlockSpacing.NONE)
        }
        return flat
    }

    private fun buildKnownSongDurations(input: HomeCompositionInput): Map<String, Int> {
        val map = HashMap<String, Int>()
        fun record(
            id: String?,
            title: String?,
            artist: String?,
            durationSec: Int?,
        ) {
            if (durationSec == null || durationSec <= 0) return
            if (!id.isNullOrBlank()) map[id] = durationSec
            canonicalSongKey(title, artist)?.let { map.putIfAbsent(it, durationSec) }
        }
        input.quickPicks.forEach { song ->
            record(song.id, song.song.title, song.artists.firstOrNull()?.name, song.song.duration)
        }
        input.forgottenFavorites.forEach { song ->
            record(song.id, song.song.title, song.artists.firstOrNull()?.name, song.song.duration)
        }
        input.keepListening.filterIsInstance<Song>().forEach { song ->
            record(song.id, song.song.title, song.artists.firstOrNull()?.name, song.song.duration)
        }
        input.speedDialItems.filterIsInstance<Song>().forEach { song ->
            record(song.id, song.song.title, song.artists.firstOrNull()?.name, song.song.duration)
        }
        input.favoritePlaylist?.tracks.orEmpty().forEach { song ->
            record(song.id, song.song.title, song.artists.firstOrNull()?.name, song.song.duration)
        }
        input.algoSections.forEach { section ->
            section.songs.forEach { meta ->
                record(meta.id, meta.title, meta.artists.firstOrNull()?.name, meta.duration)
            }
        }
        return map
    }

    internal fun HomeCardModel.adjacentIdentityKeys(): Set<String> {
        val keys = HashSet<String>(4)
        canonicalKey?.takeIf { it.isNotBlank() }?.let { keys += it }
        when (val t = target) {
            is HomeItemTarget.YouTube -> keys += "id:${t.item.id}"
            is HomeItemTarget.Local -> keys += "id:${t.item.id}"
            is HomeItemTarget.Spotify ->
                when (val sp = t.item) {
                    is SpotifyHomeFeedItem.Album -> keys += "id:${sp.id}"
                    is SpotifyHomeFeedItem.Artist -> keys += "id:${sp.id}"
                    is SpotifyHomeFeedItem.Playlist -> keys += "id:${sp.id}"
                }
            is HomeItemTarget.AlgoPick -> keys += "id:${t.song.id}"
            is HomeItemTarget.Browse -> keys += "id:${t.browseId}"
            is HomeItemTarget.LocalRoute -> keys += "id:${t.route}"
        }
        val titleNorm = normalizeKeyToken(title)
        if (titleNorm.isNotEmpty()) {
            val primaryArtist =
                normalizeKeyToken(
                    subtitle
                        ?.substringBefore("·")
                        ?.substringBefore(",")
                        ?.trim(),
                )
            keys += "media:$titleNorm|$primaryArtist"
        }
        return keys
    }

    private fun HomeCardModel.collidesWithAny(keys: Set<String>): Boolean {
        if (keys.isEmpty()) return false
        return adjacentIdentityKeys().any { it in keys }
    }

    private fun buildInMemorySongsByArtist(
        input: HomeCompositionInput,
        knownSongDurations: Map<String, Int> = emptyMap(),
    ): Map<String, List<HomeTrackRowModel>> {
        val map = LinkedHashMap<String, MutableList<HomeTrackRowModel>>()
        fun addSong(artistRaw: String?, row: HomeTrackRowModel) {
            val norm = normalizeKeyToken(artistRaw)
            if (norm.isEmpty()) return
            map.getOrPut(norm) { mutableListOf() }.add(row)
        }
        input.quickPicks.forEach { song ->
            addSong(song.artists.firstOrNull()?.name, song.toTrackRow())
        }
        input.forgottenFavorites.forEach { song ->
            addSong(song.artists.firstOrNull()?.name, song.toTrackRow())
        }
        input.blendedShelves.forEach { shelf ->
            shelf.items.forEach { item ->
                val song = (item as? HomeShelfItem.YouTube)?.item as? SongItem ?: return@forEach
                if (!song.isPodcast) {
                    addSong(song.artists.firstOrNull()?.name, song.toTrackRow(knownSongDurations))
                }
            }
        }
        return map
    }

    /**
     * Builds the explicit classification metadata line for [HomeBlock.WideCoverCard] (Tipo A):
     * - Always includes explicit media type (`Album`, `EP`, `Single`, `Playlist`, `Podcast`).
     * - Appends `"New release"` ONLY when [HomeCardModel.isVerifiedNewRelease] is strictly true.
     */
    internal fun buildWideCoverMetadata(
        card: HomeCardModel,
        labels: HomeComposerLabels,
    ): String {
        val parts = mutableListOf<String>()
        val artistPart = card.subtitle?.substringBefore("·")?.trim()?.takeIf { it.isNotBlank() }
        if (artistPart != null) parts += artistPart
        val kindPart =
            when {
                card.isPodcast || card.kind == MediaCardKind.Podcast -> labels.podcastsLabel
                card.kind == MediaCardKind.Playlist -> labels.playlistLabel
                else ->
                    when (val t = card.target) {
                        is HomeItemTarget.YouTube -> {
                            val alb = t.item as? AlbumItem
                            when (alb?.releaseType) {
                                AlbumReleaseType.SINGLE -> labels.singleLabel
                                AlbumReleaseType.EP -> labels.epLabel
                                AlbumReleaseType.ALBUM -> labels.albumLabel
                                null -> labels.playlistLabel
                            }
                        }
                        is HomeItemTarget.Spotify -> {
                            val alb = t.item as? SpotifyHomeFeedItem.Album
                            when (AlbumReleaseType.fromLabel(alb?.albumType)) {
                                AlbumReleaseType.SINGLE -> labels.singleLabel
                                AlbumReleaseType.EP -> labels.epLabel
                                AlbumReleaseType.ALBUM -> labels.albumLabel
                            }
                        }
                        else -> labels.albumLabel
                    }
            }
        // Avoid duplicating the label if subtitle already ends with it
        if (artistPart == null || !artistPart.equals(kindPart, ignoreCase = true)) {
            parts += kindPart
        }
        if (card.isVerifiedNewRelease) {
            parts += labels.newReleaseLabel
        }
        return parts.joinToString(" · ")
    }

    private fun takeUniqueCards(
        candidates: List<HomeCardModel>,
        limit: Int,
        seenCanonicalKeys: MutableSet<String>,
        minRequired: Int = 1,
    ): List<HomeCardModel> {
        val out = ArrayList<HomeCardModel>(limit)
        val localIds = HashSet<String>(limit)
        val stagedKeys = ArrayList<String>(limit)
        for (card in candidates) {
            if (out.size >= limit) break
            if (!localIds.add(card.id)) continue
            val canon = card.canonicalKey ?: "${card.kind.name.lowercase(Locale.ROOT)}:${normalizeKeyToken(card.title)}"
            if (canon.isNotBlank() && (canon in seenCanonicalKeys || canon in stagedKeys)) continue
            if (canon.isNotBlank()) stagedKeys += canon
            out += card
        }
        if (out.size < minRequired) return emptyList()
        seenCanonicalKeys.addAll(stagedKeys)
        return out
    }

    private fun takeUniqueTracks(
        candidates: List<HomeTrackRowModel>,
        limit: Int,
        seenCanonicalKeys: MutableSet<String>,
        minRequired: Int = 1,
    ): List<HomeTrackRowModel> {
        val out = ArrayList<HomeTrackRowModel>(limit)
        val localIds = HashSet<String>(limit)
        val stagedKeys = ArrayList<String>(limit)
        for (row in candidates) {
            if (out.size >= limit) break
            if (!localIds.add(row.id)) continue
            val canon = row.canonicalKey ?: canonicalSongKey(row.title, row.artist)
            if (canon != null && (canon in seenCanonicalKeys || canon in stagedKeys)) continue
            if (canon != null) stagedKeys += canon
            out += row
        }
        if (out.size < minRequired) return emptyList()
        seenCanonicalKeys.addAll(stagedKeys)
        return out
    }

    internal fun isPodcastKeyword(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val lower = text.lowercase(Locale.ROOT)
        return "podcast" in lower ||
            "episod" in lower ||
            "your shows" in lower ||
            "i tuoi programmi" in lower ||
            "shows to try" in lower ||
            "programmi da provare" in lower
    }

    internal fun YTItem.isPodcastContent(): Boolean =
        this is PodcastItem || this is EpisodeItem || (this is SongItem && isPodcast)

    // ── Model Mappers ───────────────────────────────────────────────────────────────

    private fun HomeShelfItem.toHomeCard(
        labels: HomeComposerLabels,
        isStrictReleaseShelf: Boolean,
        currentYear: Int,
    ): HomeCardModel? =
        when (this) {
            is HomeShelfItem.YouTube -> item.toHomeCard(labels, isStrictReleaseShelf, currentYear)
            is HomeShelfItem.Spotify -> item.toHomeCard(isStrictReleaseShelf)
        }

    private fun YTItem.toHomeCard(
        labels: HomeComposerLabels,
        isStrictReleaseShelf: Boolean,
        currentYear: Int,
    ): HomeCardModel {
        val isLiked = isLikedSongsPlaylistId(id) || isLikedSongsArtworkUrl(thumbnail)
        val category = classifyYouTubeItem(this)
        val kind =
            when (category) {
                HomeItemCategory.PODCAST -> MediaCardKind.Podcast
                HomeItemCategory.SONG -> MediaCardKind.Song
                HomeItemCategory.ALBUM -> MediaCardKind.Album
                HomeItemCategory.ARTIST -> MediaCardKind.Artist
                HomeItemCategory.EDITORIAL_PLAYLIST,
                HomeItemCategory.USER_OR_PUBLIC_PLAYLIST,
                HomeItemCategory.PERSONAL_MIX,
                -> MediaCardKind.Playlist
            }
        val description =
            when (this) {
                is EpisodeItem ->
                    this.description?.takeIf { it.isNotBlank() }
                        ?: listOfNotNull(podcast?.name, dateText, durationText)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                            .takeIf { it.isNotBlank() }
                is PodcastItem -> author?.name?.takeIf { it.isNotBlank() }
                is PlaylistItem -> this.description?.takeIf { it.isNotBlank() }
                else -> null
            }
        val verifiedNewRelease =
            category == HomeItemCategory.ALBUM &&
                (isStrictReleaseShelf || (this is AlbumItem && this.year != null && currentYear > 0 && this.year == currentYear))

        return HomeCardModel(
            id = "yt_$id",
            title = if (isLiked) labels.likedTitle else title,
            subtitle = subtitleText(),
            description = description,
            artworkUrl = if (isLiked) VibraLikedSongsCoverUri else thumbnail,
            kind = kind,
            category = category,
            hasBakedArtworkTitle = hasBakedArtworkTitle(this),
            isPodcast = category == HomeItemCategory.PODCAST,
            isVerifiedNewRelease = verifiedNewRelease,
            target = HomeItemTarget.YouTube(this),
            canonicalKey = canonicalYouTubeKey(this),
        )
    }

    private fun SpotifyHomeFeedItem.toHomeCard(isStrictReleaseShelf: Boolean): HomeCardModel {
        val category = classifySpotifyItem(this)
        return when (this) {
            is SpotifyHomeFeedItem.Album ->
                HomeCardModel(
                    id = "sp_alb_$id",
                    title = name,
                    subtitle = subtitleText(),
                    artworkUrl = imageUrl,
                    kind = MediaCardKind.Album,
                    category = HomeItemCategory.ALBUM,
                    hasBakedArtworkTitle = false,
                    isPodcast = false,
                    isVerifiedNewRelease = isStrictReleaseShelf,
                    target = HomeItemTarget.Spotify(this),
                    canonicalKey = canonicalSpotifyKey(this),
                )
            is SpotifyHomeFeedItem.Artist ->
                HomeCardModel(
                    id = "sp_art_$id",
                    title = name,
                    subtitle = null,
                    artworkUrl = imageUrl,
                    kind = MediaCardKind.Artist,
                    category = HomeItemCategory.ARTIST,
                    hasBakedArtworkTitle = false,
                    isPodcast = false,
                    isVerifiedNewRelease = false,
                    target = HomeItemTarget.Spotify(this),
                    canonicalKey = canonicalSpotifyKey(this),
                )
            is SpotifyHomeFeedItem.Playlist ->
                HomeCardModel(
                    id = "sp_pl_$id",
                    title = name,
                    subtitle = subtitleText(),
                    description = description?.takeIf { it.isNotBlank() },
                    artworkUrl = imageUrl,
                    kind = MediaCardKind.Playlist,
                    category = category,
                    hasBakedArtworkTitle = hasBakedArtworkTitle(this),
                    isPodcast = false,
                    isVerifiedNewRelease = false,
                    target = HomeItemTarget.Spotify(this),
                    canonicalKey = canonicalSpotifyKey(this),
                )
        }
    }

    private fun LocalItem.toHomeCard(labels: HomeComposerLabels): HomeCardModel {
        val isLiked = isLikedSongsPlaylistId(id) || isLikedSongsArtworkUrl(coverUrl)
        val isPod = (this as? Song)?.song?.isPodcast == true
        val kind =
            when (this) {
                is Song -> if (isPod) MediaCardKind.Podcast else MediaCardKind.Song
                is Album -> MediaCardKind.Album
                is Artist -> MediaCardKind.Artist
                is Playlist -> MediaCardKind.Playlist
            }
        val category =
            when (this) {
                is Song -> if (isPod) HomeItemCategory.PODCAST else HomeItemCategory.SONG
                is Album -> HomeItemCategory.ALBUM
                is Artist -> HomeItemCategory.ARTIST
                is Playlist -> HomeItemCategory.USER_OR_PUBLIC_PLAYLIST
            }
        return HomeCardModel(
            id = "loc_${this::class.simpleName}_$id",
            title = if (isLiked) labels.likedTitle else title,
            subtitle = subtitleText(),
            artworkUrl = if (isLiked) VibraLikedSongsCoverUri else coverUrl,
            kind = kind,
            category = category,
            hasBakedArtworkTitle = false,
            isPodcast = isPod,
            isVerifiedNewRelease = false,
            target = HomeItemTarget.Local(this),
            canonicalKey = canonicalLocalKey(this),
        )
    }

    private fun MediaMetadata.toHomeCard(
        queue: ImmutableItems<MediaMetadata>,
        queueTitle: String,
    ): HomeCardModel =
        HomeCardModel(
            id = "algo_$id",
            title = title,
            subtitle = artists.joinToString { it.name }.takeIf { it.isNotBlank() },
            artworkUrl = thumbnailUrl,
            kind = MediaCardKind.Song,
            category = HomeItemCategory.SONG,
            hasBakedArtworkTitle = false,
            isPodcast = false,
            isVerifiedNewRelease = false,
            target = HomeItemTarget.AlgoPick(this, queue, queueTitle),
            canonicalKey = canonicalSongKey(title, artists.firstOrNull()?.name),
        )

    private fun SongItem.toTrackRow(knownSongDurations: Map<String, Int> = emptyMap()): HomeTrackRowModel {
        val canon = canonicalSongKey(title, artists.firstOrNull()?.name)
        val resolvedDuration =
            duration?.takeIf { it > 0 }
                ?: knownSongDurations[id]
                ?: canon?.let { knownSongDurations[it] }
        return HomeTrackRowModel(
            id = "yt_song_$id",
            title = title,
            artist = artists.joinToString { it.name },
            artworkUrl = thumbnail,
            durationText = formatDurationSeconds(resolvedDuration),
            isExplicit = explicit,
            target = HomeItemTarget.YouTube(this),
            canonicalKey = canon,
        )
    }

    private fun Song.toTrackRow(): HomeTrackRowModel =
        HomeTrackRowModel(
            id = "loc_song_$id",
            title = song.title,
            artist = artists.joinToString { it.name },
            artworkUrl = thumbnailUrl,
            durationText = formatDurationSeconds(song.duration),
            isExplicit = song.explicit,
            target = HomeItemTarget.Local(this),
            canonicalKey = canonicalSongKey(song.title, artists.firstOrNull()?.name),
        )

    private fun MediaMetadata.toTrackRow(
        queue: ImmutableItems<MediaMetadata>,
        queueTitle: String,
    ): HomeTrackRowModel =
        HomeTrackRowModel(
            id = "algo_song_$id",
            title = title,
            artist = artists.joinToString { it.name },
            artworkUrl = thumbnailUrl,
            durationText = formatDurationSeconds(duration),
            isExplicit = explicit,
            target = HomeItemTarget.AlgoPick(this, queue, queueTitle),
            canonicalKey = canonicalSongKey(title, artists.firstOrNull()?.name),
        )

    internal fun collectAmbientCovers(blocks: List<HomeBlock>): ImmutableItems<String> {
        val urls = LinkedHashSet<String>(8)
        for (block in blocks) {
            if (urls.size >= 6) break
            when (block) {
                is HomeBlock.QuickAccessRow -> block.items.forEach { it.artworkUrl?.let { u -> if (u.isNotBlank()) urls += u } }
                is HomeBlock.WideCoverCard -> block.card.artworkUrl?.let { if (it.isNotBlank()) urls += it }
                is HomeBlock.WideBleedCard -> block.card.artworkUrl?.let { if (it.isNotBlank()) urls += it }
                is HomeBlock.BentoOnePlusTwo -> block.lead.artworkUrl?.let { if (it.isNotBlank()) urls += it }
                is HomeBlock.ThreeColGrid -> block.items.firstOrNull()?.artworkUrl?.let { if (it.isNotBlank()) urls += it }
                is HomeBlock.RhythmicGrid -> block.items.firstOrNull()?.artworkUrl?.let { if (it.isNotBlank()) urls += it }
                is HomeBlock.GroupedTracklist -> block.tracks.firstOrNull()?.artworkUrl?.let { if (it.isNotBlank()) urls += it }
                is HomeBlock.UpcomingReleases -> block.items.firstOrNull()?.release?.artworkUrl?.let { if (it.isNotBlank()) urls += it }
            }
        }
        return urls.take(6).toImmutableItems()
    }
}

/**
 * Thread-safe, stateful Append-Only Session Lock ledger owned by [app.vibra.algo.home.AlgoHomeViewModel]
 * (or instantiated directly in unit tests).
 *
 * Guarantees:
 * - Strict thread-safety (`@Synchronized`) across concurrent pull-to-refresh / async updates.
 * - Strict unique `HomeBlock.key` invariant across every emitted block in the session.
 * - Viewport-Height Cooldown continuity across initial commit and async appended batches.
 * - At most ONE `3×2` personal mix grid per entire session.
 */
class HomeFeedSessionLedger {
    private var activeSessionId: String? = null
    private var activePodcastMode: Boolean = false
    private val committedBlocks = mutableListOf<HomeBlock>()
    private val committedBlockKeys = HashSet<String>()
    private val committedCanonicalKeys = HashSet<String>()
    private val committedShelfKeys = HashSet<String>()
    private val deferredUnits = mutableListOf<HomeLayoutComposer.HomeMacroUnit>()
    private val lastSeenDpByFamily = HashMap<HomeBlockFamily, Float>()
    private val lastEndDpByFamily = HashMap<HomeBlockFamily, Float>()
    private var cumulativeHeightDp: Float = 0f
    private var lastWasThreeCol: Boolean = false
    private var lastWeight: VisualWeight? = null
    private var lastPrimaryFamily: HomeBlockFamily? = null
    private var hasSlot0 = false
    private var hasFavorites = false
    private var hasUpcoming = false
    private var usedThreeByTwoPersonalMix = false
    private var appendBatchIndex = 0

    @Synchronized
    fun deferredCount(): Int = deferredUnits.size

    @Synchronized
    fun reset(newSessionId: String? = null) {
        activeSessionId = newSessionId
        committedBlocks.clear()
        committedBlockKeys.clear()
        committedCanonicalKeys.clear()
        committedShelfKeys.clear()
        deferredUnits.clear()
        lastSeenDpByFamily.clear()
        lastEndDpByFamily.clear()
        cumulativeHeightDp = 0f
        lastWasThreeCol = false
        lastWeight = null
        lastPrimaryFamily = null
        hasSlot0 = false
        hasFavorites = false
        hasUpcoming = false
        usedThreeByTwoPersonalMix = false
        appendBatchIndex = 0
    }

    @Synchronized
    fun composeOrAppend(input: HomeCompositionInput): HomeComposedFeed {
        val podcastMode = input.separatePodcasts && input.isPodcastMode
        if (activeSessionId != input.sessionId || activePodcastMode != podcastMode) {
            reset(input.sessionId)
            activePodcastMode = podcastMode
        }

        val isInitialCommit = committedBlocks.isEmpty()
        val batch =
            HomeLayoutComposer.buildUnits(
                input = input,
                seenCanonicalKeys = committedCanonicalKeys,
                seenShelfKeys = committedShelfKeys,
                allowSlot0 = isInitialCommit && !hasSlot0,
                allowFavorites = !hasFavorites,
                allowUpcoming = !hasUpcoming,
                allowThreeByTwoPersonalMix = !usedThreeByTwoPersonalMix,
                appendBatchIndex = appendBatchIndex,
            )

        val candidateUnits =
            if (deferredUnits.isEmpty()) {
                batch.units
            } else {
                batch.units + deferredUnits
            }

        if (batch.slot0 == null && candidateUnits.isEmpty()) {
            return HomeComposedFeed(
                sessionId = input.sessionId,
                blocks = committedBlocks.toList().toImmutableItems(),
                ambientCoverUrls = HomeLayoutComposer.collectAmbientCovers(committedBlocks),
                isPodcastOnlyMode = podcastMode,
            )
        }

        var cursorDp = cumulativeHeightDp
        if (batch.slot0 != null) {
            cursorDp += batch.slot0.estimatedHeightDp()
        }

        val slot0AvoidKeys =
            if (batch.slot0 != null) {
                batch.slot0.items.flatMapTo(HashSet()) { with(HomeLayoutComposer) { it.adjacentIdentityKeys() } }
            } else {
                emptySet()
            }
        val arranged =
            HomeLayoutComposer.arrangeUnitsWithViewportCooldown(
                units = candidateUnits,
                initialCumulativeDp = cursorDp,
                initialLastSeenDp = lastSeenDpByFamily,
                initialLastEndDp = lastEndDpByFamily,
                initialLastWasThreeCol = lastWasThreeCol,
                initialLastWeight = lastWeight,
                initialLastPrimaryFamily = lastPrimaryFamily,
                avoidAdjacentLeadKeys = slot0AvoidKeys,
            )
        deferredUnits.clear()
        deferredUnits.addAll(arranged.deferred.take(MAX_DEFERRED_UNITS))
        val rawFlatBlocks =
            HomeLayoutComposer.flattenWithSpacing(
                slot0 = batch.slot0,
                orderedUnits = arranged.ordered,
            )

        if (rawFlatBlocks.isNotEmpty()) {
            if (committedBlocks.isNotEmpty()) {
                val prevLastIdx = committedBlocks.lastIndex
                committedBlocks[prevLastIdx] = committedBlocks[prevLastIdx].withSpacing(HomeBlockSpacing.SECTION)
            }
            for (block in rawFlatBlocks) {
                val uniqueKey = ensureUniqueKey(block.key)
                committedBlocks += if (uniqueKey == block.key) block else block.withKey(uniqueKey)
            }
            if (batch.slot0 != null) hasSlot0 = true
            if (batch.consumedFavorites) hasFavorites = true
            if (batch.consumedUpcoming) hasUpcoming = true
            if (batch.usedThreeByTwoPersonalMix) usedThreeByTwoPersonalMix = true
            lastSeenDpByFamily.clear()
            lastSeenDpByFamily.putAll(arranged.lastSeenDp)
            lastEndDpByFamily.clear()
            lastEndDpByFamily.putAll(arranged.lastEndDp)
            cumulativeHeightDp = arranged.cumulativeDp
            lastWasThreeCol = arranged.lastWasThreeCol
            lastWeight = arranged.lastWeight
            lastPrimaryFamily = arranged.lastPrimaryFamily
            appendBatchIndex++
        }

        return HomeComposedFeed(
            sessionId = input.sessionId,
            blocks = committedBlocks.toList().toImmutableItems(),
            ambientCoverUrls = HomeLayoutComposer.collectAmbientCovers(committedBlocks),
            isPodcastOnlyMode = podcastMode,
        )
    }

    private fun ensureUniqueKey(rawKey: String): String {
        if (committedBlockKeys.add(rawKey)) return rawKey
        var suffix = 2
        while (true) {
            val candidate = "${rawKey}_$suffix"
            if (committedBlockKeys.add(candidate)) return candidate
            suffix++
        }
    }

    private companion object {
        const val MAX_DEFERRED_UNITS = 24
    }
}
