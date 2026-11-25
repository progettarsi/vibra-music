/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.home

import app.vibra.algo.home.itemTaste
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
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
    private const val EDITORIAL_SPOTIFY_PRIOR = 0.06
    private const val TOP_SPOTIFY_MIN_SLOT = 2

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
                val prior =
                    when {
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
    ): List<HomeShelf> {
        if (spotifyShelves.isEmpty()) {
            val rankedYt =
                if (profile != null) {
                    scoreAndOrderSingleSource(youtubeShelves, profile, bucket, now, artistLookup)
                } else {
                    youtubeShelves
                }
            return deduplicateShelves(rankedYt, initialSeenKeys)
        }
        if (youtubeShelves.isEmpty()) {
            val rankedSp =
                if (profile != null) {
                    scoreAndOrderSingleSource(spotifyShelves, profile, bucket, now, artistLookup)
                } else {
                    spotifyShelves.sortedByDescending { if (it.isPersonalMixShelf) 1 else 0 }
                }
            return deduplicateShelves(rankedSp, initialSeenKeys)
        }

        val ytQueue =
            ArrayDeque(
                scoreShelvesForBlend(youtubeShelves, profile, bucket, now, artistLookup)
                    .sortedByDescending { it.score },
            )
        val spQueue =
            ArrayDeque(
                scoreShelvesForBlend(spotifyShelves, profile, bucket, now, artistLookup)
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
    ): List<HomeShelf> {
        if (spotifyShelves.isEmpty()) return currentShelves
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

    private fun scoreAndOrderSingleSource(
        shelves: List<HomeShelf>,
        profile: ProfileView,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
    ): List<HomeShelf> {
        val rawTaste =
            shelves.map { shelf ->
                val best = shelf.items.map { shelfItemTaste(it, profile, bucket, now, artistLookup) }.sortedDescending().take(4)
                shelf to if (best.isEmpty()) 0.0 else best.average()
            }
        // Preserve original feed order if the profile has no signal for any shelf.
        if (rawTaste.none { it.second != 0.0 }) return shelves
        return rawTaste.sortedByDescending { it.second }.map { it.first }
    }

    private fun scoreShelvesForBlend(
        shelves: List<HomeShelf>,
        profile: ProfileView?,
        bucket: Int,
        now: Long,
        artistLookup: SpotifyArtistLookup,
    ): List<ScoredHomeShelf> {
        val count = shelves.size.coerceAtLeast(1)
        return shelves.mapIndexed { idx, shelf ->
            val rankFraction = idx.toDouble() / count.toDouble()
            val score =
                if (profile != null) {
                    val best = shelf.items.map { shelfItemTaste(it, profile, bucket, now, artistLookup) }.sortedDescending().take(4)
                    val taste = if (best.isEmpty()) 0.0 else best.average()
                    val posPrior = NATIVE_POSITION_WEIGHT * (1.0 - rankFraction)
                    val mixBonus = if (shelf.isPersonalMixShelf) PERSONAL_MIX_SHELF_BONUS else 0.0
                    taste + posPrior + mixBonus
                } else {
                    val posScore = 1.0 - rankFraction
                    val mixBonus = if (shelf.isPersonalMixShelf) 0.15 else 0.0
                    posScore + mixBonus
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
        if (SECONDARY_PERSONAL_MIX_KEYWORDS.any { it in title } || CORE_PERSONAL_MIX_KEYWORDS.any { it in title }) {
            return true
        }
        val playlists = section.items.filterIsInstance<SpotifyHomeFeedItem.Playlist>()
        if (playlists.isEmpty()) return false
        val personalCount =
            playlists.count { pl ->
                !pl.madeForUsername.isNullOrBlank() ||
                    CORE_PERSONAL_MIX_KEYWORDS.any { it in pl.name.lowercase(Locale.ROOT) }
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
