/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.home

import app.vibra.algo.home.itemTaste
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
import app.vibra.ui.home.HomeItemTarget
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedSection
import java.util.Locale

/** Provenance of a Home shelf for balanced cross-source interleaving. */
enum class HomeShelfSource { YOUTUBE, SPOTIFY }

/** A unified item that can sit inside any Home shelf block. */
sealed interface HomeShelfItem {
    val itemKey: String

    data class YouTube(val item: YTItem) : HomeShelfItem {
        override val itemKey: String = "yt_${item.id}"
    }

    data class Spotify(val item: SpotifyHomeFeedItem) : HomeShelfItem {
        override val itemKey: String = "sp_${item.uri}"
    }
}

/** A unified Home shelf from either YouTube Music or Spotify. */
data class HomeShelf(
    val key: String,
    val title: String?,
    val source: HomeShelfSource,
    val items: List<HomeShelfItem>,
    val browseId: String? = null,
    val isPersonalMixShelf: Boolean = false,
    val originalIndex: Int = 0,
)

/** A mix candidate for the quick-start mood cookies beside For You. */
sealed interface ForYouMixCandidate {
    val label: String

    data class YouTube(val item: PlaylistItem) : ForYouMixCandidate {
        override val label: String = item.title
    }

    data class Spotify(val item: SpotifyHomeFeedItem.Playlist) : ForYouMixCandidate {
        override val label: String = item.name
    }
}

/**
 * Lightweight, lock-free mapping from Spotify artist identifiers and normalized names to local
 * (YouTube/Room) artist IDs so [ProfileView] can score Spotify shelves with zero network calls.
 */
data class SpotifyArtistLookup(
    val bySpotifyArtistId: Map<String, String> = emptyMap(),
    val byNormalizedName: Map<String, String> = emptyMap(),
) {
    fun resolveLocalId(spotifyId: String?, name: String?): String? {
        if (!spotifyId.isNullOrBlank()) {
            bySpotifyArtistId[spotifyId]?.let { return it }
        }
        if (!name.isNullOrBlank()) {
            val normalized = SpotifyMapper.normalizeArtist(name)
            if (normalized.isNotEmpty()) {
                byNormalizedName[normalized]?.let { return it }
            }
        }
        return null
    }

    companion object {
        val EMPTY = SpotifyArtistLookup()
    }
}

/**
 * Snapshot of recently exposed Home shelves and item keys used to apply impression decay
 * and surface fresh / rotated shelves near the top on manual refresh or time-of-day shifts.
 */
data class HomeFeedFreshnessContext(
    val shownShelvesAtMs: Map<String, Long> = emptyMap(),
    val shownItemKeys: Set<String> = emptySet(),
    val refreshSeed: Long = 0L,
    val cooldownMs: Long = DEFAULT_SHELF_COOLDOWN_MS,
    /** Persistent ignored exposure counts per canonical identity key (from Room `algo_home_impression`). */
    val ignoredItemCounts: Map<String, Int> = emptyMap(),
    val ignorePenaltyStep: Double = 0.20,
    val ignoreCooldownThreshold: Int = 3,
) {
    val isActive: Boolean
        get() = shownShelvesAtMs.isNotEmpty() || shownItemKeys.isNotEmpty() || refreshSeed != 0L

    val hasIgnoredFeedback: Boolean
        get() = ignoredItemCounts.isNotEmpty()

    companion object {
        const val DEFAULT_SHELF_COOLDOWN_MS: Long = 3L * 60L * 60L * 1_000L
        val NONE = HomeFeedFreshnessContext()
    }
}

/**
 * Thread-safe in-memory tracker for top Home shelves & items exposed during recent sessions.
 * Drives freshness rotation so manual refresh and day-part shifts bring new content to the top.
 */
class HomeShelfImpressionTracker(
    private val cooldownMs: Long = HomeFeedFreshnessContext.DEFAULT_SHELF_COOLDOWN_MS,
) {
    private val shelfShownAtMs = HashMap<String, Long>()
    private val itemShownAtMs = HashMap<String, Long>()

    @Synchronized
    fun snapshot(
        nowMs: Long,
        refreshSeed: Long,
    ): HomeFeedFreshnessContext {
        prune(nowMs)
        return HomeFeedFreshnessContext(
            shownShelvesAtMs = HashMap(shelfShownAtMs),
            shownItemKeys = HashSet(itemShownAtMs.keys),
            refreshSeed = refreshSeed,
            cooldownMs = cooldownMs,
        )
    }

    @Synchronized
    fun recordTopShelves(
        shelves: List<HomeShelf>,
        nowMs: Long,
        maxShelves: Int = 6,
    ) {
        prune(nowMs)
        shelves.take(maxShelves).forEach { shelf ->
            shelfShownAtMs[shelf.key] = nowMs
            shelf.items.take(4).forEach { item ->
                HomeFeedBlender.canonicalIdentityKey(item)?.let { key ->
                    itemShownAtMs[key] = nowMs
                }
            }
        }
    }

    @Synchronized
    fun clear() {
        shelfShownAtMs.clear()
        itemShownAtMs.clear()
    }

    private fun prune(nowMs: Long) {
        shelfShownAtMs.entries.removeIf { (_, at) -> nowMs - at !in 0L until cooldownMs }
        itemShownAtMs.entries.removeIf { (_, at) -> nowMs - at !in 0L until cooldownMs }
    }
}

/**
 * Pure, deterministic blender that merges YouTube Music and Spotify Home feeds into one cohesive,
 * deduplicated, taste-ranked stream of shelves without visual separation or source clumping.
 */
object HomeFeedBlender {
    private const val MAX_CONSECUTIVE_SAME_SOURCE = 2
    private const val SOURCE_BALANCE_BONUS = 0.08
    private const val PERSONAL_MIX_SHELF_BONUS = 0.07
    private const val NATIVE_POSITION_WEIGHT = 0.14
    private const val CORE_SPOTIFY_MIX_PRIOR = 0.38
    private const val MADE_FOR_SPOTIFY_PRIOR = 0.26
    private const val EDITORIAL_SPOTIFY_PRIOR = 0.04
    private const val TOP_SPOTIFY_MIN_SLOT = 2
    private const val FRESH_UNSEEN_SHELF_BONUS = 0.28
    private const val MAX_SHELF_IMPRESSION_PENALTY = 0.46
    private const val REFRESH_SEED_JITTER_AMPLITUDE = 0.08
    private const val NEGATIVE_ITEM_TASTE_CUTOFF = -0.15
    private const val OUT_OF_CONTEXT_DEMOTION = 0.24
    const val DEFAULT_RELEVANCE_THRESHOLD = 0.06

    private val GENERIC_OUT_OF_CONTEXT_SHELF_KEYWORDS =
        listOf(
            "charts",
            "classific",
            "trending",
            "tendenze",
            "top 50",
            "top 100",
            "top 20",
            "viral 50",
            "hits of ",
            "today's top hits",
            "hot hits",
            "happy hits",
            "moods & genres",
            "mood e generi",
            "global top",
        )

    private val SEASONAL_HOLIDAY_PLAYLIST_REGEX =
        Regex(
            """(?iu)(?:^|[^\p{L}\p{N}])(?:christmas|xmas|x-mas|natale|nataliz[iaeo]|navidad|navideñ[ao]|weihnacht\p{L}*|babbo\s+natale|santa\s+claus|jingle\s+bells|happy\s+holidays?|holiday\s+(?:hits|classics|music|mix|party|playlist|favorites|favourites|cheer|vibes|songs|tunes|pop|jazz|rock|season|spirit)|festive\s+(?:hits|classics|music|mix|party|playlist|favorites|favourites|vibes|songs)|(?:canzoni|musiche|canti|classici|hit|hits|mix|playlist)\s+(?:di\s+|del\s+)?natale|(?:spirito|magia|musica|musiche|canzoni|playlist|classici|atmosfera)\s+delle\s+feste|(?:joyeux|chansons\s+de|musique\s+de|classiques\s+de)\s+no[eë]l)(?:$|[^\p{L}\p{N}])""",
        )

    /** True when a playlist title is a generic seasonal/holiday compilation (e.g. Christmas/Natale). */
    fun isGenericSeasonalOrHolidayPlaylist(title: String?): Boolean {
        if (title.isNullOrBlank()) return false
        return SEASONAL_HOLIDAY_PLAYLIST_REGEX.containsMatchIn(title)
    }

    /** True when a shelf is a generic global chart / trending / seasonal / editorial hits bucket. */
    fun isGenericChartOrTrendingShelf(shelf: HomeShelf): Boolean {
        val browse = shelf.browseId?.lowercase(Locale.ROOT).orEmpty()
        if ("charts" in browse || "trending" in browse || "moods_and_genres" in browse) return true
        val title = shelf.title?.lowercase(Locale.ROOT).orEmpty()
        if (title.isEmpty()) return false
        return GENERIC_OUT_OF_CONTEXT_SHELF_KEYWORDS.any { it in title } ||
            isGenericSeasonalOrHolidayPlaylist(title)
    }

    private val EXCLUDED_SPOTIFY_TYPENAMES =
        setOf(
            "HomeShortsSectionData",
            "HomeOnboardingSectionData",
            "HomePodcastsSectionData",
            "HomeAudiobooksSectionData",
            "HomeShowsSectionData",
        )

    private val EXCLUDED_CATEGORY_KEYWORDS =
        listOf(
            "podcast",
            "audiobook",
            "audiolibr",
            "episode",
            "episod",
            "your shows",
            "i tuoi programmi",
            "shows to try",
            "programmi da provare",
            "comedy",
            "news & politics",
        )

    private val CORE_PERSONAL_MIX_KEYWORDS =
        listOf(
            "daily mix",
            "discover weekly",
            "release radar",
            "daylist",
            "on repeat",
            "repeat rewind",
            "time capsule",
            "mix del giorno",
            "scoperte della settimana",
            "radar delle novità",
            "radar delle novita",
        )

    private val SECONDARY_PERSONAL_MIX_KEYWORDS =
        listOf(
            "blend",
            "made for",
            "creato per",
            "creati per",
            "your top",
            "mix",
        )

    private val DESCRIPTION_ARTIST_SPLIT = Regex("\\s*(?:,|&|\\band\\b|\\be\\b|\\bcon\\b|\\bwith\\b|\\be altro\\b|\\band more\\b)\\s*", RegexOption.IGNORE_CASE)

    private val NEW_RELEASES_TITLE_KEYWORDS =
        listOf(
            "new release",
            "nuove uscite",
            "nuovi album",
            "new albums",
            "nouvelles sorties",
            "neuerscheinungen",
            "nuevos lanzamientos",
            "novos lançamentos",
            "novos lancamentos",
        )

    /** True when a shelf represents a New Releases section (for cross-source Spotify+YTM fusion). */
    fun isNewReleasesShelf(shelf: HomeShelf): Boolean {
        val browse = shelf.browseId?.lowercase(Locale.ROOT).orEmpty()
        if (browse.contains("new_releases")) return true
        val lower = shelf.title?.lowercase(Locale.ROOT).orEmpty()
        return lower.isNotEmpty() && NEW_RELEASES_TITLE_KEYWORDS.any { it in lower }
    }

    /**
     * Converts Spotify What's New albums into a dynamic-priority [HomeShelf] and, when a YouTube
     * Music "New releases" shelf is also present, fuses both into a single deduplicated shelf with
     * Spotify items leading (higher reliability) and YTM extras trailing.
     */
    fun fuseNewReleasesShelves(
        youtubeShelves: List<HomeShelf>,
        spotifyShelves: List<HomeShelf>,
        spotifyNewReleases: List<SpotifyAlbum>,
        newReleasesTitle: String,
        blockedArtistNames: Set<String> = emptySet(),
    ): Pair<List<HomeShelf>, List<HomeShelf>> {
        if (spotifyNewReleases.isEmpty()) return youtubeShelves to spotifyShelves

        val normalizedBlocked =
            blockedArtistNames
                .map { SpotifyMapper.normalizeArtist(it) }
                .filter { it.isNotEmpty() }
                .toSet()

        val spItems =
            spotifyNewReleases
                .mapNotNull { album ->
                    if (album.id.isBlank() || album.name.isBlank()) return@mapNotNull null
                    val item =
                        SpotifyHomeFeedItem.Album(
                            uri = album.uri ?: "spotify:album:${album.id}",
                            id = album.id,
                            name = album.name,
                            albumType = album.albumType,
                            artists = album.artists,
                            imageUrl = album.images.firstOrNull()?.url,
                        )
                    if (isBlockedSpotifyItem(item, normalizedBlocked)) null else HomeShelfItem.Spotify(item)
                }
        if (spItems.isEmpty()) return youtubeShelves to spotifyShelves

        val ytNewReleases = youtubeShelves.filter(::isNewReleasesShelf)
        val remainingYt = youtubeShelves.filterNot(::isNewReleasesShelf)
        val spExistingNewReleases = spotifyShelves.filter(::isNewReleasesShelf)
        val remainingSp = spotifyShelves.filterNot(::isNewReleasesShelf)

        val seenKeys = HashSet<String>()
        val fusedItems = ArrayList<HomeShelfItem>(spItems.size + ytNewReleases.sumOf { it.items.size })
        fun addUnique(items: List<HomeShelfItem>) {
            for (item in items) {
                val key = canonicalIdentityKey(item)
                if (key == null || seenKeys.add(key)) {
                    fusedItems += item
                }
            }
        }

        // Priority order: Spotify What's New -> any existing Spotify new-release shelf -> YTM new releases.
        addUnique(spItems)
        spExistingNewReleases.forEach { addUnique(it.items) }
        ytNewReleases.forEach { addUnique(it.items) }

        val resolvedTitle =
            ytNewReleases.firstOrNull()?.title?.takeIf { it.isNotBlank() }
                ?: spExistingNewReleases.firstOrNull()?.title?.takeIf { it.isNotBlank() }
                ?: newReleasesTitle.ifBlank { "New releases" }

        // Medium dynamic position (not pinned to top): sits naturally in the middle band and moves
        // up or down with ProfileView interaction.
        val mediumIndex = (remainingSp.size / 2).coerceIn(2, 5)
        val fusedShelf =
            HomeShelf(
                key = if (ytNewReleases.isNotEmpty()) "fused_new_releases" else "sp_new_releases",
                title = resolvedTitle,
                source = HomeShelfSource.SPOTIFY,
                items = fusedItems,
                browseId = ytNewReleases.firstOrNull()?.browseId,
                isPersonalMixShelf = false,
                originalIndex = mediumIndex,
            )

        val updatedSp =
            ArrayList<HomeShelf>(remainingSp.size + 1).apply {
                val insertAt = mediumIndex.coerceAtMost(remainingSp.size)
                addAll(remainingSp.subList(0, insertAt))
                add(fusedShelf)
                addAll(remainingSp.subList(insertAt, remainingSp.size))
            }
        return remainingYt to updatedSp
    }

    /** True when a Spotify home section should not appear in Vibra's music-only Home. */
    fun isExcludedSpotifySection(section: SpotifyHomeFeedSection): Boolean {
        if (section.typename in EXCLUDED_SPOTIFY_TYPENAMES) return true
        val title = section.title?.lowercase(Locale.ROOT).orEmpty()
        if (title.isNotEmpty() && EXCLUDED_CATEGORY_KEYWORDS.any { it in title }) return true
        return section.items.isEmpty()
    }

    /** Converts a [SpotifyHomeFeed] into music-only [HomeShelf] entries, filtering blocked artists. */
    fun spotifyFeedToShelves(
        feed: SpotifyHomeFeed,
        blockedArtistNames: Set<String> = emptySet(),
    ): List<HomeShelf> {
        val normalizedBlocked =
            blockedArtistNames
                .map { SpotifyMapper.normalizeArtist(it) }
                .filter { it.isNotEmpty() }
                .toSet()

        return feed.sections
            .asSequence()
            .filterNot(::isExcludedSpotifySection)
            .mapIndexedNotNull { idx, section ->
                val filteredItems =
                    section.items
                        .filterNot { item -> isBlockedSpotifyItem(item, normalizedBlocked) }
                        .map { HomeShelfItem.Spotify(it) }
                if (filteredItems.isEmpty()) return@mapIndexedNotNull null
                val personalMix = isPersonalMixSection(section)
                val stableKey =
                    "sp_section_${section.sectionUri.ifBlank { section.title.orEmpty() }}_${section.items.firstOrNull()?.uri.orEmpty()}"
                HomeShelf(
                    key = stableKey,
                    title = section.title?.takeIf { it.isNotBlank() },
                    source = HomeShelfSource.SPOTIFY,
                    items = filteredItems,
                    browseId = null,
                    isPersonalMixShelf = personalMix,
                    originalIndex = idx,
                )
            }.toList()
    }

    /** Computes a taste score in roughly `-1..1` for any unified Home shelf item. */
    fun shelfItemTaste(
        item: HomeShelfItem,
        profile: ProfileView,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
    ): Double =
        when (item) {
            is HomeShelfItem.YouTube -> itemTaste(item.item, profile, bucket, now)
            is HomeShelfItem.Spotify -> spotifyItemTaste(item.item, profile, bucket, now, artistLookup)
        }

    /** Computes a taste score for a Spotify Home item using local artist mappings and personalization priors. */
    fun spotifyItemTaste(
        item: SpotifyHomeFeedItem,
        profile: ProfileView,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
    ): Double {
        fun artistScore(spotifyId: String?, name: String?): Double {
            val localId = artistLookup.resolveLocalId(spotifyId, name) ?: return 0.0
            return profile.affinity(AffinityKind.ARTIST, localId, bucket, now)
        }
        return when (item) {
            is SpotifyHomeFeedItem.Artist -> artistScore(item.id, item.name)
            is SpotifyHomeFeedItem.Album ->
                item.artists.maxOfOrNull { artistScore(it.id, it.name) } ?: 0.0
            is SpotifyHomeFeedItem.Playlist -> {
                val lowerName = item.name.lowercase(Locale.ROOT)
                val isSeasonal = isGenericSeasonalOrHolidayPlaylist(item.name)
                val prior =
                    when {
                        isSeasonal -> 0.0
                        CORE_PERSONAL_MIX_KEYWORDS.any { it in lowerName } -> CORE_SPOTIFY_MIX_PRIOR
                        !item.madeForUsername.isNullOrBlank() || SECONDARY_PERSONAL_MIX_KEYWORDS.any { it in lowerName } ->
                            MADE_FOR_SPOTIFY_PRIOR
                        else -> EDITORIAL_SPOTIFY_PRIOR
                    }
                val descriptionAffinity = descriptionArtistAffinity(item.description, profile, bucket, now, artistLookup)
                // Combine the personalization prior with any recognized artist affinity from the mix description.
                if (descriptionAffinity > 0.0) {
                    (prior + descriptionAffinity * 0.65).coerceAtMost(0.98)
                } else {
                    prior
                }
            }
        }
    }

    /**
     * Blends YouTube and Spotify shelves into a single ranked, source-balanced, cross-source
     * deduplicated list.
     *
     * When [profile] is null (personalization disabled), uses native feed order + personal mix
     * priority with balanced interleaving. When [profile] is present, ranks shelves by top-4 item
     * taste blended with a gentle native position prior and source-diversity guardrails.
     */
    fun blendHomeShelves(
        youtubeShelves: List<HomeShelf>,
        spotifyShelves: List<HomeShelf>,
        profile: ProfileView?,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup = SpotifyArtistLookup.EMPTY,
        initialSeenKeys: Set<String> = emptySet(),
        ytmSignedIn: Boolean = true,
        spotifyNewReleases: List<SpotifyAlbum> = emptyList(),
        newReleasesTitle: String = "New releases",
        blockedArtistNames: Set<String> = emptySet(),
        freshness: HomeFeedFreshnessContext = HomeFeedFreshnessContext.NONE,
        minRelevanceThreshold: Double = 0.0,
    ): List<HomeShelf> {
        val (fusedYt, fusedSp) =
            fuseNewReleasesShelves(
                youtubeShelves = youtubeShelves,
                spotifyShelves = spotifyShelves,
                spotifyNewReleases = spotifyNewReleases,
                newReleasesTitle = newReleasesTitle,
                blockedArtistNames = blockedArtistNames,
            )

        // Filter out-of-context generic shelves & negative-affinity items when relevance floor is enabled,
        // and rotate unseen items ahead of recently shown items inside each shelf.
        val effectiveYt =
            prepareShelvesForFeed(
                shelves = fusedYt,
                profile = profile,
                bucket = bucket,
                now = now,
                artistLookup = artistLookup,
                freshness = freshness,
                minRelevanceThreshold = minRelevanceThreshold,
            )
        val effectiveSp =
            prepareShelvesForFeed(
                shelves = fusedSp,
                profile = profile,
                bucket = bucket,
                now = now,
                artistLookup = artistLookup,
                freshness = freshness,
                minRelevanceThreshold = minRelevanceThreshold,
            )

        if (effectiveSp.isEmpty()) {
            val rankedYt =
                if (profile != null || freshness.isActive || freshness.hasIgnoredFeedback) {
                    scoreAndOrderSingleSource(effectiveYt, profile, bucket, now, artistLookup, freshness)
                } else {
                    effectiveYt
                }
            return deduplicateShelves(rankedYt, initialSeenKeys)
        }
        if (effectiveYt.isEmpty()) {
            val rankedSp =
                scoreShelvesForBlend(effectiveSp, profile, bucket, now, artistLookup, freshness)
                    .sortedByDescending { it.score }
                    .map { it.shelf }
            return deduplicateShelves(rankedSp, initialSeenKeys)
        }

        // Spotify-only user (YouTube Music logged out): lead with personalized Spotify shelves and
        // keep generic logged-out YouTube Music charts as a deduplicated discovery tail below.
        if (!ytmSignedIn) {
            val rankedSp =
                scoreShelvesForBlend(effectiveSp, profile, bucket, now, artistLookup, freshness)
                    .sortedByDescending { it.score }
                    .map { it.shelf }
            val rankedYt =
                if (profile != null || freshness.isActive || freshness.hasIgnoredFeedback) {
                    scoreAndOrderSingleSource(effectiveYt, profile, bucket, now, artistLookup, freshness)
                } else {
                    effectiveYt
                }
            return deduplicateShelves(rankedSp + rankedYt, initialSeenKeys)
        }

        val ytQueue =
            ArrayDeque(
                scoreShelvesForBlend(effectiveYt, profile, bucket, now, artistLookup, freshness)
                    .sortedByDescending { it.score },
            )
        val spQueue =
            ArrayDeque(
                scoreShelvesForBlend(effectiveSp, profile, bucket, now, artistLookup, freshness)
                    .sortedByDescending { it.score },
            )

        val blended = ArrayList<HomeShelf>(ytQueue.size + spQueue.size)
        var lastSource: HomeShelfSource? = null
        var consecutiveCount = 0
        var ytEmitted = 0
        var spEmitted = 0

        while (ytQueue.isNotEmpty() || spQueue.isNotEmpty()) {
            val next =
                when {
                    ytQueue.isEmpty() -> spQueue.removeFirst()
                    spQueue.isEmpty() -> ytQueue.removeFirst()
                    else -> {
                        val ytHead = ytQueue.first()
                        val spHead = spQueue.first()
                        val mustSwitchToSpotify =
                            lastSource == HomeShelfSource.YOUTUBE && consecutiveCount >= MAX_CONSECUTIVE_SAME_SOURCE
                        val mustSwitchToYouTube =
                            lastSource == HomeShelfSource.SPOTIFY && consecutiveCount >= MAX_CONSECUTIVE_SAME_SOURCE
                        // Ensure Spotify's best personalized shelf surfaces near the top of the Home.
                        val surfaceTopSpotifyMix =
                            spEmitted == 0 && blended.size == TOP_SPOTIFY_MIN_SLOT && spHead.shelf.isPersonalMixShelf

                        when {
                            mustSwitchToSpotify || surfaceTopSpotifyMix -> spQueue.removeFirst()
                            mustSwitchToYouTube -> ytQueue.removeFirst()
                            else -> {
                                val ytAdjusted =
                                    ytHead.score + if (ytEmitted < spEmitted) SOURCE_BALANCE_BONUS else 0.0
                                val spAdjusted =
                                    spHead.score + if (spEmitted < ytEmitted) SOURCE_BALANCE_BONUS else 0.0
                                if (spAdjusted > ytAdjusted) spQueue.removeFirst() else ytQueue.removeFirst()
                            }
                        }
                    }
                }

            blended += next.shelf
            if (next.shelf.source == HomeShelfSource.YOUTUBE) ytEmitted++ else spEmitted++
            if (next.shelf.source == lastSource) {
                consecutiveCount++
            } else {
                lastSource = next.shelf.source
                consecutiveCount = 1
            }
        }

        return deduplicateShelves(blended, initialSeenKeys)
    }

    /**
     * When Spotify arrives late after the listener has already started scrolling, keeps the
     * [lockedPrefixCount] leading shelves frozen in place so nothing on screen shifts, and blends
     * Spotify shelves into the remaining shelves below the fold with full deduplication.
     */
    fun mergeLateSpotifyBelowFold(
        currentShelves: List<HomeShelf>,
        spotifyShelves: List<HomeShelf>,
        lockedPrefixCount: Int,
        profile: ProfileView?,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup = SpotifyArtistLookup.EMPTY,
        initialSeenKeys: Set<String> = emptySet(),
        ytmSignedIn: Boolean = true,
        spotifyNewReleases: List<SpotifyAlbum> = emptyList(),
        newReleasesTitle: String = "New releases",
        blockedArtistNames: Set<String> = emptySet(),
        freshness: HomeFeedFreshnessContext = HomeFeedFreshnessContext.NONE,
        minRelevanceThreshold: Double = 0.0,
    ): List<HomeShelf> {
        if (spotifyShelves.isEmpty() && spotifyNewReleases.isEmpty()) return currentShelves
        val safePrefix = lockedPrefixCount.coerceIn(0, currentShelves.size)
        val lockedHead = currentShelves.take(safePrefix)
        val tailYoutube = currentShelves.drop(safePrefix).filter { it.source == HomeShelfSource.YOUTUBE }
        val seenInHead =
            initialSeenKeys +
                lockedHead
                    .asSequence()
                    .flatMap { it.items.asSequence() }
                    .mapNotNull(::canonicalIdentityKey)
                    .toSet()
        val blendedTail =
            blendHomeShelves(
                youtubeShelves = tailYoutube,
                spotifyShelves = spotifyShelves,
                profile = profile,
                bucket = bucket,
                now = now,
                artistLookup = artistLookup,
                initialSeenKeys = seenInHead,
                ytmSignedIn = ytmSignedIn,
                spotifyNewReleases = spotifyNewReleases,
                newReleasesTitle = newReleasesTitle,
                blockedArtistNames = blockedArtistNames,
                freshness = freshness,
                minRelevanceThreshold = minRelevanceThreshold,
            )
        return lockedHead + blendedTail
    }

    /** Removes duplicate albums, artists, playlists and songs across ordered shelves. */
    fun deduplicateShelves(
        shelves: List<HomeShelf>,
        initialSeenKeys: Set<String> = emptySet(),
    ): List<HomeShelf> {
        val seen = HashSet<String>(initialSeenKeys)
        val result = ArrayList<HomeShelf>(shelves.size)

        for (shelf in shelves) {
            val originalSize = shelf.items.size
            val kept = ArrayList<HomeShelfItem>(originalSize)
            for (item in shelf.items) {
                val key = canonicalIdentityKey(item)
                if (key == null || seen.add(key)) {
                    kept += item
                }
            }
            // Drop shelves that were hollowed out by cross-source deduplication.
            if (kept.isEmpty()) continue
            if (originalSize >= 2 && kept.size < 2) continue
            result += if (kept.size == originalSize) shelf else shelf.copy(items = kept)
        }
        return result
    }

    /**
     * Picks up to [limit] quick-start mix cookies for the For You block, balancing YouTube mixes
     * and Spotify personalized mixes (daylist, Daily Mix, Discover Weekly, Release Radar) without
     * title duplication.
     */
    fun selectForYouMixes(
        youtubeMixes: List<PlaylistItem>,
        spotifyFeed: SpotifyHomeFeed?,
        limit: Int = 2,
    ): List<ForYouMixCandidate> {
        if (limit <= 0) return emptyList()
        val ytCandidates =
            youtubeMixes
                .filterNot { isGenericSeasonalOrHolidayPlaylist(it.title) }
                .distinctBy { it.id }
                .map { ForYouMixCandidate.YouTube(it) }
        val spCandidates =
            spotifyFeed
                ?.let(::extractSpotifyPersonalMixes)
                .orEmpty()
                .map { ForYouMixCandidate.Spotify(it) }

        if (spCandidates.isEmpty()) return ytCandidates.take(limit)
        if (ytCandidates.isEmpty()) return spCandidates.take(limit)

        val picked = ArrayList<ForYouMixCandidate>(limit)
        val seenTitles = HashSet<String>()
        fun tryAdd(candidate: ForYouMixCandidate): Boolean {
            val norm = SpotifyMapper.normalizePlaylistName(candidate.label)
            if (norm.isNotEmpty() && !seenTitles.add(norm)) return false
            picked += candidate
            return true
        }

        // Interleave 1 YouTube mix + 1 Spotify personal mix so both services shine in For You.
        var yi = 0
        var si = 0
        while (picked.size < limit && (yi < ytCandidates.size || si < spCandidates.size)) {
            if (yi < ytCandidates.size && picked.size < limit) {
                tryAdd(ytCandidates[yi++])
            }
            if (si < spCandidates.size && picked.size < limit) {
                tryAdd(spCandidates[si++])
            }
        }
        return picked
    }

    /** Canonical identity keys for already-surfaced local items (e.g. Keep Listening). */
    fun canonicalKeysForLocalItems(items: List<LocalItem>): Set<String> =
        items.mapNotNull(::canonicalIdentityKey).toSet()

    /** Canonical cross-source identity key for any interactive Home target. */
    fun canonicalIdentityKey(target: HomeItemTarget): String? =
        when (target) {
            is HomeItemTarget.YouTube -> canonicalIdentityKey(target.item)
            is HomeItemTarget.Spotify -> canonicalIdentityKey(target.item)
            is HomeItemTarget.Local -> canonicalIdentityKey(target.item)
            is HomeItemTarget.AlgoPick -> {
                val title = SpotifyMapper.normalizeTitle(target.song.title)
                val artist = SpotifyMapper.normalizeArtist(target.song.artists.firstOrNull()?.name.orEmpty())
                if (title.isEmpty()) null else "song:$title|$artist"
            }
            is HomeItemTarget.Browse ->
                target.browseId.removePrefix("VL").takeIf { it.isNotBlank() }?.let { "browse:$it" }
            is HomeItemTarget.LocalRoute -> null
        }

    /** Canonical cross-source identity key for deduplicating YouTube and Spotify items. */
    fun canonicalIdentityKey(item: HomeShelfItem): String? =
        when (item) {
            is HomeShelfItem.YouTube -> canonicalIdentityKey(item.item)
            is HomeShelfItem.Spotify -> canonicalIdentityKey(item.item)
        }

    fun canonicalIdentityKey(item: YTItem): String? =
        when (item) {
            is ArtistItem ->
                SpotifyMapper.normalizeArtist(item.title).takeIf { it.isNotEmpty() }?.let { "artist:$it" }
            is AlbumItem -> {
                val title = SpotifyMapper.normalizeAlbumTitle(item.title)
                val artist = SpotifyMapper.normalizeArtist(item.artists?.firstOrNull()?.name.orEmpty())
                if (title.isEmpty()) null else "album:$title|$artist"
            }
            is PlaylistItem ->
                SpotifyMapper.normalizePlaylistName(item.title).takeIf { it.isNotEmpty() }?.let { "playlist:$it" }
            is SongItem -> {
                val title = SpotifyMapper.normalizeTitle(item.title)
                val artist = SpotifyMapper.normalizeArtist(item.artists.firstOrNull()?.name.orEmpty())
                if (title.isEmpty()) null else "song:$title|$artist"
            }
            else -> null
        }

    fun canonicalIdentityKey(item: SpotifyHomeFeedItem): String? =
        when (item) {
            is SpotifyHomeFeedItem.Artist ->
                SpotifyMapper.normalizeArtist(item.name).takeIf { it.isNotEmpty() }?.let { "artist:$it" }
            is SpotifyHomeFeedItem.Album -> {
                val title = SpotifyMapper.normalizeAlbumTitle(item.name)
                val artist = SpotifyMapper.normalizeArtist(item.artists.firstOrNull()?.name.orEmpty())
                if (title.isEmpty()) null else "album:$title|$artist"
            }
            is SpotifyHomeFeedItem.Playlist ->
                SpotifyMapper.normalizePlaylistName(item.name).takeIf { it.isNotEmpty() }?.let { "playlist:$it" }
        }

    fun canonicalIdentityKey(item: LocalItem): String? =
        when (item) {
            is Artist ->
                SpotifyMapper.normalizeArtist(item.title).takeIf { it.isNotEmpty() }?.let { "artist:$it" }
            is Album -> {
                val title = SpotifyMapper.normalizeAlbumTitle(item.title)
                val artist = SpotifyMapper.normalizeArtist(item.artists.firstOrNull()?.name.orEmpty())
                if (title.isEmpty()) null else "album:$title|$artist"
            }
            is Playlist ->
                SpotifyMapper.normalizePlaylistName(item.title).takeIf { it.isNotEmpty() }?.let { "playlist:$it" }
            is Song -> {
                val title = SpotifyMapper.normalizeTitle(item.title)
                val artist = SpotifyMapper.normalizeArtist(item.artists.firstOrNull()?.name.orEmpty())
                if (title.isEmpty()) null else "song:$title|$artist"
            }
        }

    // ── Internals ──────────────────────────────────────────────────────────────────

    private data class ScoredHomeShelf(
        val shelf: HomeShelf,
        val score: Double,
    )

    private fun prepareShelvesForFeed(
        shelves: List<HomeShelf>,
        profile: ProfileView?,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
        freshness: HomeFeedFreshnessContext,
        minRelevanceThreshold: Double,
    ): List<HomeShelf> {
        if (shelves.isEmpty()) return emptyList()

        // Step 1: Rotate unseen items ahead of recently shown items inside each shelf,
        // apply persistent ignore cooldown/demotion, and prune clearly disliked items when active.
        val refined =
            shelves.mapNotNull { shelf ->
                val filteredItems =
                    if (profile != null && minRelevanceThreshold > 0.0) {
                        shelf.items.filter { item ->
                            val taste = shelfItemTaste(item, profile, bucket, now, artistLookup)
                            if (taste < NEGATIVE_ITEM_TASTE_CUTOFF) return@filter false
                            val seasonalPlaylistTitle =
                                when (item) {
                                    is HomeShelfItem.YouTube -> (item.item as? PlaylistItem)?.title
                                    is HomeShelfItem.Spotify -> (item.item as? SpotifyHomeFeedItem.Playlist)?.name
                                }
                            if (isGenericSeasonalOrHolidayPlaylist(seasonalPlaylistTitle) && taste < minRelevanceThreshold) {
                                return@filter false
                            }
                            true
                        }
                    } else {
                        shelf.items
                    }
                if (filteredItems.isEmpty()) return@mapNotNull null

                val cooledItems =
                    if (profile != null && freshness.hasIgnoredFeedback) {
                        val threshold = freshness.ignoreCooldownThreshold.coerceAtLeast(1)
                        val active =
                            filteredItems.filter { item ->
                                val key = canonicalIdentityKey(item)
                                (key?.let { freshness.ignoredItemCounts[it] } ?: 0) < threshold
                            }
                        // Never empty an entire shelf if all items are cooled down; keep least-ignored tail.
                        if (active.isNotEmpty()) active else filteredItems
                    } else {
                        filteredItems
                    }

                val orderedItems =
                    if (cooledItems.size > 1 && (freshness.shownItemKeys.isNotEmpty() || (profile != null && freshness.hasIgnoredFeedback))) {
                        cooledItems
                            .withIndex()
                            .sortedWith(
                                compareBy<IndexedValue<HomeShelfItem>>(
                                    { indexed ->
                                        if (profile != null && freshness.hasIgnoredFeedback) {
                                            canonicalIdentityKey(indexed.value)?.let { freshness.ignoredItemCounts[it] } ?: 0
                                        } else {
                                            0
                                        }
                                    },
                                    { indexed ->
                                        val key = canonicalIdentityKey(indexed.value)
                                        if (key != null && key in freshness.shownItemKeys) 1 else 0
                                    },
                                    { indexed -> indexed.index },
                                ),
                            ).map { it.value }
                    } else {
                        cooledItems
                    }
                if (orderedItems === shelf.items) shelf else shelf.copy(items = orderedItems)
            }

        if (profile == null || minRelevanceThreshold <= 0.0) return refined

        // Step 2: Filter out generic chart / trending / out-of-context shelves whose items fall below
        // the user's relevance threshold whenever the user already has personalized shelves.
        val evaluated =
            refined.map { shelf ->
                val bestTaste =
                    shelf.items
                        .map { shelfItemTaste(it, profile, bucket, now, artistLookup) }
                        .sortedDescending()
                        .take(4)
                        .let { if (it.isEmpty()) 0.0 else it.average() }
                val isPersonalized =
                    shelf.isPersonalMixShelf ||
                        isNewReleasesShelf(shelf) ||
                        bestTaste >= minRelevanceThreshold
                Triple(shelf, bestTaste, isPersonalized)
            }

        val personalizedCount = evaluated.count { it.third }
        if (personalizedCount == 0) {
            // Cold-start safety: never wipe the entire feed when the local profile has no signal yet.
            return refined
        }

        val kept =
            evaluated.mapNotNull { (shelf, bestTaste, isPersonalized) ->
                val isGeneric = isGenericChartOrTrendingShelf(shelf)
                when {
                    isPersonalized -> shelf
                    isGeneric && bestTaste < minRelevanceThreshold -> null
                    bestTaste < 0.0 -> null
                    // Preserve healthy neutral/discovery/community YTM musical shelves (bestTaste == 0.0):
                    // affinity scoring promotes higher-taste shelves to the top instead of emptying the feed.
                    else -> shelf
                }
            }
        return kept.ifEmpty { refined }
    }

    private fun shelfFreshnessDelta(
        shelf: HomeShelf,
        now: Long,
        freshness: HomeFeedFreshnessContext,
    ): Double {
        if (!freshness.isActive) return 0.0
        val shownAt = freshness.shownShelvesAtMs[shelf.key]
        val exposureDelta =
            if (shownAt != null && freshness.cooldownMs > 0L) {
                val age = (now - shownAt).coerceAtLeast(0L)
                if (age < freshness.cooldownMs) {
                    val recency = 1.0 - (age.toDouble() / freshness.cooldownMs.toDouble())
                    -MAX_SHELF_IMPRESSION_PENALTY * recency
                } else {
                    FRESH_UNSEEN_SHELF_BONUS * 0.5
                }
            } else {
                FRESH_UNSEEN_SHELF_BONUS
            }
        val jitter =
            if (freshness.refreshSeed != 0L) {
                deterministicSeedJitter(freshness.refreshSeed, shelf.key) * REFRESH_SEED_JITTER_AMPLITUDE
            } else {
                0.0
            }
        return exposureDelta + jitter
    }

    private fun deterministicSeedJitter(
        seed: Long,
        key: String,
    ): Double {
        var h = seed * 0x9E3779B97F4A7C15UL.toLong()
        for (ch in key) {
            h = (h * 31L) xor ch.code.toLong()
        }
        h = (h xor (h ushr 30)) * -0x40A7B892E31B1A47L
        h = (h xor (h ushr 27)) * -0x6B2FB644EC1CE159L
        h = h xor (h ushr 31)
        val unit = (kotlin.math.abs(h % 10_000L)).toDouble() / 10_000.0
        return unit * 2.0 - 1.0
    }

    private fun ignoredShelfPenalty(
        shelf: HomeShelf,
        freshness: HomeFeedFreshnessContext,
    ): Double {
        if (!freshness.hasIgnoredFeedback || shelf.items.isEmpty()) return 0.0
        val sample = shelf.items.take(4)
        val avgIgnored =
            sample.map { item ->
                val count = canonicalIdentityKey(item)?.let { freshness.ignoredItemCounts[it] } ?: 0
                (count.coerceAtMost(5) * freshness.ignorePenaltyStep)
            }.average()
        return avgIgnored.coerceIn(0.0, 0.90)
    }

    private fun scoreAndOrderSingleSource(
        shelves: List<HomeShelf>,
        profile: ProfileView?,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
        freshness: HomeFeedFreshnessContext = HomeFeedFreshnessContext.NONE,
    ): List<HomeShelf> {
        val count = shelves.size.coerceAtLeast(1)
        val rawTaste =
            shelves.mapIndexed { idx, shelf ->
                val best =
                    if (profile != null) {
                        shelf.items.map { shelfItemTaste(it, profile, bucket, now, artistLookup) }.sortedDescending().take(4)
                    } else {
                        emptyList()
                    }
                val taste = if (best.isEmpty()) 0.0 else best.average()
                val posPrior =
                    if (freshness.isActive || freshness.hasIgnoredFeedback) {
                        NATIVE_POSITION_WEIGHT * (1.0 - idx.toDouble() / count.toDouble())
                    } else {
                        0.0
                    }
                val freshDelta = shelfFreshnessDelta(shelf, now, freshness)
                val ignorePenalty = if (profile != null) ignoredShelfPenalty(shelf, freshness) else 0.0
                val genericPenalty = if (profile != null && isGenericChartOrTrendingShelf(shelf) && taste <= 0.0) OUT_OF_CONTEXT_DEMOTION else 0.0
                Triple(shelf, taste, taste + posPrior + freshDelta - ignorePenalty - genericPenalty)
            }
        // Preserve original feed order if neither profile nor freshness nor ignored feedback has any signal.
        if (!freshness.isActive && !freshness.hasIgnoredFeedback && rawTaste.none { it.second != 0.0 }) return shelves
        return rawTaste.sortedByDescending { it.third }.map { it.first }
    }

    private fun scoreShelvesForBlend(
        shelves: List<HomeShelf>,
        profile: ProfileView?,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
        freshness: HomeFeedFreshnessContext = HomeFeedFreshnessContext.NONE,
    ): List<ScoredHomeShelf> {
        val count = shelves.size.coerceAtLeast(1)
        return shelves.mapIndexed { idx, shelf ->
            val rankFraction = idx.toDouble() / count.toDouble()
            val freshDelta = shelfFreshnessDelta(shelf, now, freshness)
            val score =
                if (profile != null) {
                    val best = shelf.items.map { shelfItemTaste(it, profile, bucket, now, artistLookup) }.sortedDescending().take(4)
                    val taste = if (best.isEmpty()) 0.0 else best.average()
                    val posPrior = NATIVE_POSITION_WEIGHT * (1.0 - rankFraction)
                    val mixBonus = if (shelf.isPersonalMixShelf) PERSONAL_MIX_SHELF_BONUS else 0.0
                    val ignorePenalty = ignoredShelfPenalty(shelf, freshness)
                    val genericPenalty = if (isGenericChartOrTrendingShelf(shelf) && taste <= 0.0) OUT_OF_CONTEXT_DEMOTION else 0.0
                    taste + posPrior + mixBonus + freshDelta - ignorePenalty - genericPenalty
                } else {
                    val posScore = 1.0 - rankFraction
                    val mixBonus = if (shelf.isPersonalMixShelf) 0.15 else 0.0
                    posScore + mixBonus + freshDelta
                }
            ScoredHomeShelf(shelf = shelf, score = score)
        }
    }

    private fun extractSpotifyPersonalMixes(feed: SpotifyHomeFeed): List<SpotifyHomeFeedItem.Playlist> {
        // Scan ALL non-podcast sections (including HomeShortsSectionData) to find daylist / Daily Mix / Discover Weekly.
        val playlists =
            feed.sections
                .asSequence()
                .filterNot { section ->
                    val title = section.title?.lowercase(Locale.ROOT).orEmpty()
                    title.isNotEmpty() && EXCLUDED_CATEGORY_KEYWORDS.any { it in title }
                }.flatMap { it.items.asSequence() }
                .filterIsInstance<SpotifyHomeFeedItem.Playlist>()
                .distinctBy { it.id }
                .toList()

        return playlists
            .mapNotNull { playlist ->
                val priority = spotifyMixPriority(playlist)
                if (priority <= 0) null else playlist to priority
            }.sortedByDescending { it.second }
            .map { it.first }
    }

    private fun spotifyMixPriority(playlist: SpotifyHomeFeedItem.Playlist): Int {
        if (isGenericSeasonalOrHolidayPlaylist(playlist.name)) return 0
        val lower = playlist.name.lowercase(Locale.ROOT)
        return when {
            "daylist" in lower -> 100
            "discover weekly" in lower || "scoperte della settimana" in lower -> 95
            "release radar" in lower || "radar delle novit" in lower -> 90
            "daily mix" in lower || "mix del giorno" in lower -> 85
            "on repeat" in lower -> 80
            !playlist.madeForUsername.isNullOrBlank() -> 70
            "mix" in lower -> 60
            else -> 0
        }
    }

    private fun isPersonalMixSection(section: SpotifyHomeFeedSection): Boolean {
        val title = section.title?.lowercase(Locale.ROOT).orEmpty()
        if (isGenericSeasonalOrHolidayPlaylist(title)) return false
        if (SECONDARY_PERSONAL_MIX_KEYWORDS.any { it in title } || CORE_PERSONAL_MIX_KEYWORDS.any { it in title }) {
            return true
        }
        val playlists = section.items.filterIsInstance<SpotifyHomeFeedItem.Playlist>()
        if (playlists.isEmpty()) return false
        val personalCount =
            playlists.count { pl ->
                !isGenericSeasonalOrHolidayPlaylist(pl.name) &&
                    (
                        !pl.madeForUsername.isNullOrBlank() ||
                            CORE_PERSONAL_MIX_KEYWORDS.any { it in pl.name.lowercase(Locale.ROOT) }
                    )
            }
        return personalCount * 2 >= section.items.size
    }

    private fun isBlockedSpotifyItem(
        item: SpotifyHomeFeedItem,
        normalizedBlocked: Set<String>,
    ): Boolean {
        if (normalizedBlocked.isEmpty()) return false
        return when (item) {
            is SpotifyHomeFeedItem.Artist -> SpotifyMapper.normalizeArtist(item.name) in normalizedBlocked
            is SpotifyHomeFeedItem.Album ->
                item.artists.any { SpotifyMapper.normalizeArtist(it.name) in normalizedBlocked }
            is SpotifyHomeFeedItem.Playlist -> false
        }
    }

    private fun descriptionArtistAffinity(
        description: String?,
        profile: ProfileView,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
    ): Double {
        if (description.isNullOrBlank() || artistLookup.byNormalizedName.isEmpty()) return 0.0
        val matches =
            DESCRIPTION_ARTIST_SPLIT
                .split(description)
                .asSequence()
                .map { it.trim() }
                .filter { it.length in 2..48 }
                .mapNotNull { candidate ->
                    val localId = artistLookup.resolveLocalId(spotifyId = null, name = candidate) ?: return@mapNotNull null
                    profile.affinity(AffinityKind.ARTIST, localId, bucket, now)
                }.filter { it > 0.0 }
                .sortedDescending()
                .take(3)
                .toList()
        return if (matches.isEmpty()) 0.0 else matches.average()
    }
}
