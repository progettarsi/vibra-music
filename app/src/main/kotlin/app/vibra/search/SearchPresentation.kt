/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.vibra.metadata.MetadataNormalization
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage

/** High-level presentation mode for the Search overlay. */
enum class SearchPresentationMode {
    /** Empty query: recent searches card + 2-column mood cards grid. */
    Idle,

    /** While typing without a confident top result: suggestions + quick item matches card. */
    TypingWithoutTopResult,

    /** Classic search results (both while typing with a top result and after submit): top result + sections + moods + filter chips. */
    ClassicResults,
}

/** Category filter chips shown above the dock in classic search view. */
enum class SearchCategoryFilter {
    All,
    Songs,
    Artists,
    Albums,
    Playlists,
    External,
}

/** Structured sections rendered in "All" mode below the optional top result card. */
@Immutable
data class ResolvedSearchOverview(
    val topResult: YTItem?,
    val songs: List<SongItem>,
    val artists: List<ArtistItem>,
    val albums: List<AlbumItem>,
    val playlists: List<PlaylistItem>,
) {
    val hasAnyResult: Boolean
        get() =
            topResult != null ||
                songs.isNotEmpty() ||
                artists.isNotEmpty() ||
                albums.isNotEmpty() ||
                playlists.isNotEmpty()
}

private const val TOP_RESULTS_SHELF_TITLE = "Top results"
private val WordRegex = Regex("[\\p{L}\\p{N}]+")
private val MultiWhitespaceRegex = Regex("\\s+")
private val NewlineRegex = Regex("\\r\\n|[\\r\\n]")

/**
 * Single shared whitespace normalizer for search queries across Dock, SearchLayer,
 * ViewModels, StabilityCoordinator, and Room search history.
 */
fun normalizeSearchWhitespace(raw: String): String =
    raw.trim().replace(MultiWhitespaceRegex, " ")

/**
 * Escapes SQLite `LIKE` wildcard characters (`\`, `%`, `_`) using `\` as the escape character.
 * Always pair with `ESCAPE '\'` in Room `@Query` definitions.
 */
fun escapeSqlLikeQuery(raw: String): String {
    if (raw.isEmpty()) return raw
    val out = StringBuilder(raw.length)
    for (ch in raw) {
        when (ch) {
            '\\', '%', '_' -> {
                out.append('\\')
                out.append(ch)
            }
            else -> out.append(ch)
        }
    }
    return out.toString()
}

/** Merges Featured and Community playlist results (Featured first, deduplicated by id). */
fun mergeCombinedPlaylists(
    featured: List<YTItem>,
    community: List<YTItem>,
): List<YTItem> {
    if (featured.isEmpty() && community.isEmpty()) return emptyList()
    return (featured + community).distinctBy { it.id }
}

/**
 * Sanitizes typed or pasted search input: replaces line breaks with single spaces,
 * truncates to [maxLength], and clamps selection/composition ranges safely.
 */
fun sanitizeSearchInput(
    value: TextFieldValue,
    maxLength: Int = 200,
): TextFieldValue {
    val raw = value.text
    val hasLineBreak = raw.indexOf('\n') >= 0 || raw.indexOf('\r') >= 0
    if (!hasLineBreak && raw.length <= maxLength) return value

    val cleaned = if (hasLineBreak) raw.replace(NewlineRegex, " ") else raw
    val truncated = if (cleaned.length > maxLength) cleaned.take(maxLength) else cleaned
    val maxIdx = truncated.length
    val clampedSelection =
        TextRange(
            start = value.selection.start.coerceIn(0, maxIdx),
            end = value.selection.end.coerceIn(0, maxIdx),
        )
    val clampedComposition =
        value.composition?.let { comp ->
            val start = comp.start.coerceIn(0, maxIdx)
            val end = comp.end.coerceIn(0, maxIdx)
            if (start < end) TextRange(start, end) else null
        }
    return value.copy(
        text = truncated,
        selection = clampedSelection,
        composition = clampedComposition,
    )
}

/** Thread-safe LRU cache with fixed TTL used by live-search caches. */
internal class TimedLruCache<V>(
    private val maxEntries: Int = 20,
    private val ttlMs: Long = 60_000L,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Entry<V>(val atMs: Long, val value: V)

    private val lock = Any()
    private val map =
        object : LinkedHashMap<String, Entry<V>>(maxEntries, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry<V>>) = size > maxEntries
        }

    fun get(key: String): V? =
        synchronized(lock) {
            val entry = map[key] ?: return null
            if (nowMillis() - entry.atMs >= ttlMs) {
                map.remove(key)
                null
            } else {
                entry.value
            }
        }

    fun put(
        key: String,
        value: V,
    ) {
        synchronized(lock) {
            map[key] = Entry(nowMillis(), value)
        }
    }

    fun remove(key: String) {
        synchronized(lock) {
            map.remove(key)
        }
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
        }
    }
}

/**
 * Pure heuristic deciding whether a candidate from YouTube's "Top results" shelf is a
 * high-confidence top result while the user is still typing.
 *
 * Short partial prefixes like "bre" stay in the clean suggestions/matches card, while exact
 * matches ("sza", "bresh") or substantial prefix/word matches ("forza gen", "led zep") promote
 * seamlessly to the full classic search view with a top result card.
 */
fun isConfidentLiveTopResult(
    query: String,
    candidate: YTItem,
): Boolean {
    val normalizedQuery = normalizeQuery(query)
    val compactQuery = normalizedQuery.replace(" ", "")
    if (compactQuery.length < 2) return false

    val normalizedTitle = normalizeQuery(candidate.title)
    if (normalizedTitle == normalizedQuery) return true

    val compactTitle = normalizedTitle.replace(" ", "")
    if (compactTitle == compactQuery) return true

    val titleWords = WordRegex.findAll(normalizedTitle).map { it.value }.toList()
    if (normalizedQuery.length >= 3 && titleWords.any { it == normalizedQuery }) return true

    if (normalizedQuery.length < 4) return false

    if (normalizedTitle.startsWith(normalizedQuery) || normalizedTitle.contains(normalizedQuery)) {
        return true
    }

    val queryWords = WordRegex.findAll(normalizedQuery).map { it.value }.toList()
    if (queryWords.isEmpty()) return false

    val searchableText =
        buildString {
            append(normalizedTitle)
            when (candidate) {
                is SongItem -> candidate.artists.forEach { append(' ').append(normalizeQuery(it.name)) }
                is AlbumItem -> candidate.artists.orEmpty().forEach { append(' ').append(normalizeQuery(it.name)) }
                is PlaylistItem -> candidate.author?.name?.let { append(' ').append(normalizeQuery(it)) }
                else -> Unit
            }
        }
    val searchableWords = WordRegex.findAll(searchableText).map { it.value }.toList()
    return queryWords.all { qw -> searchableWords.any { sw -> sw.startsWith(qw) } }
}

/**
 * Extracts a genuine top result from [summaryPage] if YouTube returned a "Top results" card shelf.
 * When [requireLiveConfidence] is true (while typing), filters out weak/unrelated matches on short prefixes.
 */
fun resolveTopResult(
    query: String,
    summaryPage: SearchSummaryPage?,
    requireLiveConfidence: Boolean,
): YTItem? {
    val topShelf =
        summaryPage
            ?.summaries
            ?.firstOrNull { it.title.equals(TOP_RESULTS_SHELF_TITLE, ignoreCase = true) }
            ?: return null
    val candidate =
        topShelf.items.firstOrNull { it !is PodcastItem && it !is EpisodeItem }
            ?: return null
    return if (!requireLiveConfidence || isConfidentLiveTopResult(query, candidate)) {
        candidate
    } else {
        null
    }
}

/**
 * Resolves the active [SearchPresentationMode] for the overlay.
 *
 * Keeps the user in [SearchPresentationMode.TypingWithoutTopResult] while typing so late-arriving
 * `searchSummary` responses never hijack the viewport or discard personalized `recommendedItems`
 * under the user's thumb; [SearchPresentationMode.ClassicResults] activates strictly on explicit
 * submit or category filter selection.
 */
fun resolveSearchPresentationMode(
    query: String,
    isSubmitted: Boolean,
    hasActiveCategoryFilter: Boolean,
    @Suppress("UNUSED_PARAMETER") liveTopResult: YTItem? = null,
): SearchPresentationMode =
    when {
        query.isBlank() -> SearchPresentationMode.Idle
        isSubmitted || hasActiveCategoryFilter -> SearchPresentationMode.ClassicResults
        else -> SearchPresentationMode.TypingWithoutTopResult
    }

/**
 * Organizes search items into a top result + non-duplicate categorized lists for "All" mode.
 * Preserves [recommendedItems] from autocomplete (preventing regional/trending matches seen while
 * typing from disappearing on submit), applies optional local listening/library [affinity] boost,
 * and excludes podcasts/episodes per Vibra's design guidelines.
 */
fun buildSearchOverview(
    topResult: YTItem?,
    summaryPage: SearchSummaryPage?,
    songsFromFilter: List<YTItem> = emptyList(),
    artistsFromFilter: List<YTItem> = emptyList(),
    albumsFromFilter: List<YTItem> = emptyList(),
    playlistsFromFilter: List<YTItem> = emptyList(),
    recommendedItems: List<YTItem> = emptyList(),
    query: String = "",
    affinity: SearchLocalAffinity = SearchLocalAffinity.EMPTY,
): ResolvedSearchOverview {
    val summaryItems = summaryPage?.summaries.orEmpty().flatMap { it.items }
    val supportedRecommended =
        recommendedItems.filter { it is SongItem || it is ArtistItem || it is AlbumItem || it is PlaylistItem }

    val allCandidatesForTop =
        buildList {
            addAll(supportedRecommended)
            addAll(songsFromFilter)
            addAll(artistsFromFilter)
            addAll(albumsFromFilter)
            addAll(summaryItems)
        }.filter { it is SongItem || it is ArtistItem || it is AlbumItem || it is PlaylistItem }

    val effectiveTopResult =
        resolvePersonalizedTopResult(
            query = query,
            nativeTopResult = topResult,
            candidates = allCandidatesForTop,
            affinity = affinity,
        )

    // If a locally preferred candidate was promoted above YouTube's native topResult, retain the
    // displaced native topResult inside its category so no result is ever dropped.
    val displacedNativeTop =
        topResult?.takeIf {
            effectiveTopResult != null &&
                (it::class != effectiveTopResult::class || it.id != effectiveTopResult.id)
        }

    fun YTItem.isTop(): Boolean =
        effectiveTopResult != null && this::class == effectiveTopResult::class && this.id == effectiveTopResult.id

    val recommendedSongs = supportedRecommended.filterIsInstance<SongItem>()
    val recommendedArtists = supportedRecommended.filterIsInstance<ArtistItem>()
    val recommendedAlbums = supportedRecommended.filterIsInstance<AlbumItem>()
    val recommendedPlaylists = supportedRecommended.filterIsInstance<PlaylistItem>()

    val songs =
        boostByLocalAffinity(
            query = query,
            items =
                buildList {
                    addAll(recommendedSongs)
                    (displacedNativeTop as? SongItem)?.let(::add)
                    addAll(songsFromFilter.filterIsInstance<SongItem>())
                    addAll(summaryItems.filterIsInstance<SongItem>())
                }.distinctBy { it.id }.filterNot { it.isTop() },
            affinity = affinity,
        )

    val artists =
        boostByLocalAffinity(
            query = query,
            items =
                buildList {
                    addAll(recommendedArtists)
                    (displacedNativeTop as? ArtistItem)?.let(::add)
                    addAll(artistsFromFilter.filterIsInstance<ArtistItem>())
                    addAll(summaryItems.filterIsInstance<ArtistItem>())
                }.distinctBy { it.id }.filterNot { it.isTop() },
            affinity = affinity,
        )

    val albums =
        boostByLocalAffinity(
            query = query,
            items =
                buildList {
                    addAll(recommendedAlbums)
                    (displacedNativeTop as? AlbumItem)?.let(::add)
                    addAll(albumsFromFilter.filterIsInstance<AlbumItem>())
                    addAll(summaryItems.filterIsInstance<AlbumItem>())
                }.distinctBy { it.id }.filterNot { it.isTop() },
            affinity = affinity,
        )

    val playlists =
        buildList {
            addAll(recommendedPlaylists)
            (displacedNativeTop as? PlaylistItem)?.let(::add)
            addAll(playlistsFromFilter.filterIsInstance<PlaylistItem>())
            addAll(summaryItems.filterIsInstance<PlaylistItem>())
        }.distinctBy { it.id }.filterNot { it.isTop() }

    return ResolvedSearchOverview(
        topResult = effectiveTopResult,
        songs = songs,
        artists = artists,
        albums = albums,
        playlists = playlists,
    )
}

/**
 * Merges quick direct matches while typing, keeping autocomplete [recommendedItems] stably ahead
 * of late-arriving [summaryItems] so visible regional/trending matches never get pushed off-screen
 * when `searchSummary` arrives 250ms later, while lifting matching local library/listened items.
 */
fun buildTypingQuickMatches(
    recommendedItems: List<YTItem>,
    summaryItems: List<YTItem>,
    limit: Int = 4,
    query: String = "",
    affinity: SearchLocalAffinity = SearchLocalAffinity.EMPTY,
): List<YTItem> {
    val supportedRecommended =
        recommendedItems.filter { it is SongItem || it is ArtistItem || it is AlbumItem || it is PlaylistItem }
    val supportedSummary =
        summaryItems.filter { it is SongItem || it is ArtistItem || it is AlbumItem || it is PlaylistItem }
    val merged =
        (supportedRecommended + supportedSummary)
            .distinctBy { it::class to it.id }
    val personalized = boostByLocalAffinity(query = query, items = merged, affinity = affinity)
    return personalized.take(limit)
}

/**
 * Formats contextual metadata for a search item row or top result card:
 * e.g. "Artist", "Song · Bresh", "Album · Led Zeppelin", "Playlist · vibra".
 */
fun formatSearchSubtitle(
    kindLabel: String,
    secondaryDetail: String?,
): String {
    val detail = secondaryDetail?.trim().orEmpty()
    return if (detail.isEmpty()) kindLabel else "$kindLabel · $detail"
}

/** Stable type-scoped key for [app.vibra.ui.components.VibraArtwork] so recycled rows never reuse stale covers. */
fun searchArtworkEntityKey(item: YTItem): String = "${item::class.simpleName}:${item.id}"

/** Stable entity key for external audio catalog tracks rendered in Search. */
fun searchArtworkEntityKey(track: app.vibra.modules.core.ExternalCatalogTrack): String =
    "ext:${track.moduleId}:${track.trackId}"

/** Stable entity key for recently opened search media items. */
fun searchArtworkEntityKey(item: RecentSearchMediaItem): String =
    "recent:${item.kind.name}:${item.id}"

/**
 * Mood discovery cards appear in Idle and All overview modes only — never at the bottom of
 * paginated filtered tabs where `loadMore()` would repeatedly jump them downward.
 */
fun shouldShowSearchMoodGrid(
    mode: SearchPresentationMode,
    hasActiveCategoryFilter: Boolean,
): Boolean =
    mode == SearchPresentationMode.Idle ||
        (mode == SearchPresentationMode.ClassicResults && !hasActiveCategoryFilter)

/** Unicode NFKD normalization stripping diacritics and punctuation/symbols with Locale.ROOT. */
internal fun normalizeQuery(raw: String): String = MetadataNormalization.normalizeArtist(raw)
