/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import androidx.compose.runtime.Immutable
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/** Lightweight Room projection for local song listening/library affinity. */
data class SearchSongAffinityRow(
    val id: String,
    val liked: Boolean,
    val inLibrary: Boolean,
    val totalPlayTime: Long,
)

/** Lightweight Room projection for local artist listening/bookmark affinity. */
data class SearchArtistAffinityRow(
    val id: String,
    val name: String,
    val bookmarked: Boolean,
    val totalPlayTime: Long,
    val likedSongs: Int,
)

/** Lightweight Room projection for saved/bookmarked local albums. */
data class SearchAlbumAffinityRow(
    val id: String,
    val saved: Boolean,
)

/**
 * Pure, immutable snapshot of the user's local listening & library affinity inside VIBRA's Room DB.
 * Used strictly client-side to rank matching search results higher with zero impact on YouTube
 * account history or network requests.
 */
@Immutable
data class SearchLocalAffinity(
    val songScores: Map<String, Int> = emptyMap(),
    val artistIdScores: Map<String, Int> = emptyMap(),
    val artistNameScores: Map<String, Int> = emptyMap(),
    val albumScores: Map<String, Int> = emptyMap(),
) {
    val isEmpty: Boolean
        get() =
            songScores.isEmpty() &&
                artistIdScores.isEmpty() &&
                artistNameScores.isEmpty() &&
                albumScores.isEmpty()

    fun scoreItem(item: YTItem): Int {
        if (isEmpty) return 0
        return when (item) {
            is SongItem -> {
                val direct = songScores[item.id] ?: 0
                val artistBoost =
                    item.artists.maxOfOrNull { artist ->
                        val byId = artist.id?.let { artistIdScores[it] } ?: 0
                        val byName = artistNameScores[normalizeQuery(artist.name)] ?: 0
                        maxOf(byId, byName)
                    } ?: 0
                val albumBoost = item.album?.id?.let { albumScores[it] } ?: 0
                direct + (artistBoost * 7 / 10) + (albumBoost / 2)
            }

            is ArtistItem -> {
                val byId = artistIdScores[item.id] ?: 0
                val byName = artistNameScores[normalizeQuery(item.title)] ?: 0
                maxOf(byId, byName)
            }

            is AlbumItem -> {
                val direct = albumScores[item.id] ?: 0
                val artistBoost =
                    item.artists.orEmpty().maxOfOrNull { artist ->
                        val byId = artist.id?.let { artistIdScores[it] } ?: 0
                        val byName = artistNameScores[normalizeQuery(artist.name)] ?: 0
                        maxOf(byId, byName)
                    } ?: 0
                direct + (artistBoost * 6 / 10)
            }

            else -> 0
        }
    }

    companion object {
        val EMPTY = SearchLocalAffinity()

        /** Minimum affinity score required to promote a strongly matching result over an unrelated global Top Result. */
        const val TOP_RESULT_PROMOTION_THRESHOLD = 30

        private const val ONE_MINUTE_MS = 60_000L
        private const val TEN_MINUTES_MS = 600_000L
        private const val ONE_HOUR_MS = 3_600_000L

        fun fromRows(
            songs: List<SearchSongAffinityRow>,
            artists: List<SearchArtistAffinityRow>,
            albums: List<SearchAlbumAffinityRow>,
        ): SearchLocalAffinity {
            if (songs.isEmpty() && artists.isEmpty() && albums.isEmpty()) return EMPTY

            val songMap = HashMap<String, Int>(songs.size)
            for (row in songs) {
                var score = 0
                if (row.liked) score += 55
                if (row.inLibrary) score += 25
                score += playTimeScore(row.totalPlayTime, maxPoints = 35)
                if (score > 0) songMap[row.id] = score
            }

            val artistIdMap = HashMap<String, Int>(artists.size)
            val artistNameMap = HashMap<String, Int>(artists.size)
            for (row in artists) {
                var score = 0
                if (row.bookmarked) score += 50
                score += (row.likedSongs.coerceAtMost(5) * 8)
                score += playTimeScore(row.totalPlayTime, maxPoints = 40)
                if (score > 0) {
                    artistIdMap[row.id] = maxOf(artistIdMap[row.id] ?: 0, score)
                    val normalizedName = normalizeQuery(row.name)
                    if (normalizedName.isNotEmpty()) {
                        artistNameMap[normalizedName] = maxOf(artistNameMap[normalizedName] ?: 0, score)
                    }
                }
            }

            val albumMap = HashMap<String, Int>(albums.size)
            for (row in albums) {
                if (row.saved) albumMap[row.id] = 40
            }

            return SearchLocalAffinity(
                songScores = songMap,
                artistIdScores = artistIdMap,
                artistNameScores = artistNameMap,
                albumScores = albumMap,
            )
        }

        private fun playTimeScore(
            totalPlayTimeMs: Long,
            maxPoints: Int,
        ): Int =
            when {
                totalPlayTimeMs >= ONE_HOUR_MS -> maxPoints
                totalPlayTimeMs >= TEN_MINUTES_MS -> (maxPoints * 3) / 4
                totalPlayTimeMs >= ONE_MINUTE_MS -> maxPoints / 2
                totalPlayTimeMs > 0L -> maxPoints / 4
                else -> 0
            }
    }
}

private val AffinityWordRegex = Regex("[\\p{L}\\p{N}]+")

/**
 * Checks whether [item] is genuinely relevant to [query] before allowing local listening affinity
 * to promote it, using strict word-prefix matching so mid-word substrings (e.g. "to" in
 * "photograph", "io" in "radiohead") or empty/symbol-only queries never boost unrelated tracks.
 */
internal fun matchesQueryForAffinityBoost(
    query: String,
    item: YTItem,
): Boolean {
    val normalizedQuery = normalizeQuery(query)
    if (normalizedQuery.isEmpty()) return false
    val queryWords = AffinityWordRegex.findAll(normalizedQuery).map { it.value }.toList()
    if (queryWords.isEmpty()) return false
    val searchable =
        buildString {
            append(normalizeQuery(item.title))
            when (item) {
                is SongItem -> item.artists.forEach { append(' ').append(normalizeQuery(it.name)) }
                is AlbumItem -> item.artists.orEmpty().forEach { append(' ').append(normalizeQuery(it.name)) }
                else -> Unit
            }
        }
    val searchableWords = AffinityWordRegex.findAll(searchable).map { it.value }.toList()
    if (searchableWords.isEmpty()) return false
    if (queryWords.size == 1 && queryWords[0].length < 2) {
        return searchableWords.any { it == queryWords[0] }
    }
    return queryWords.all { qw -> searchableWords.any { sw -> sw.startsWith(qw) } }
}

private fun matchesTitleForTopResultPromotion(
    query: String,
    item: YTItem,
): Boolean {
    val normalizedQuery = normalizeQuery(query)
    val compactQuery = normalizedQuery.replace(" ", "")
    if (compactQuery.length < 2) return false
    val normalizedTitle = normalizeQuery(item.title)
    if (normalizedTitle == normalizedQuery) return true
    if (normalizedTitle.replace(" ", "") == compactQuery) return true
    val queryWords = AffinityWordRegex.findAll(normalizedQuery).map { it.value }.toList()
    if (queryWords.isEmpty()) return false
    val titleWords = AffinityWordRegex.findAll(normalizedTitle).map { it.value }.toList()
    return queryWords.all { qw -> titleWords.any { tw -> tw.startsWith(qw) } }
}

/**
 * Stably floats locally liked/listened/library items that match [query] to the top of [items],
 * leaving all non-matching or zero-affinity items in their exact native YouTube Music order.
 */
fun <T : YTItem> boostByLocalAffinity(
    query: String,
    items: List<T>,
    affinity: SearchLocalAffinity,
): List<T> {
    if (affinity.isEmpty || items.size <= 1) return items
    var anyBoosted = false
    val scores =
        IntArray(items.size) { index ->
            val item = items[index]
            val raw = affinity.scoreItem(item)
            val effective = if (raw > 0 && matchesQueryForAffinityBoost(query, item)) raw else 0
            if (effective > 0) anyBoosted = true
            effective
        }
    if (!anyBoosted) return items
    return items.indices
        .sortedByDescending { scores[it] }
        .map { items[it] }
}

/**
 * Promotes a strongly title-matching candidate with high local listening/library affinity over a
 * zero-affinity global Top Result (e.g. preferring a liked/listened local artist's track sharing
 * the exact same title as a global soundtrack), without ever demoting an exact-match Artist Top
 * Result in favor of a song whose title does not match the query.
 */
fun resolvePersonalizedTopResult(
    query: String,
    nativeTopResult: YTItem?,
    candidates: List<YTItem>,
    affinity: SearchLocalAffinity,
): YTItem? {
    if (affinity.isEmpty || query.isBlank()) return nativeTopResult
    val nativeScore = nativeTopResult?.let { affinity.scoreItem(it) } ?: 0
    if (nativeScore >= SearchLocalAffinity.TOP_RESULT_PROMOTION_THRESHOLD) return nativeTopResult

    val normalizedQuery = normalizeQuery(query)
    val nativeExactTitleMatch =
        nativeTopResult != null && normalizeQuery(nativeTopResult.title) == normalizedQuery

    var bestCandidate: YTItem? = null
    var bestScore = maxOf(nativeScore, SearchLocalAffinity.TOP_RESULT_PROMOTION_THRESHOLD - 1)
    for (candidate in candidates) {
        if (nativeTopResult != null && candidate::class == nativeTopResult::class && candidate.id == nativeTopResult.id) {
            continue
        }
        // Never demote an exact-title native Top Result (e.g. Artist "Bresh") for a different entity kind.
        if (nativeTopResult != null && nativeExactTitleMatch && candidate::class != nativeTopResult::class) {
            continue
        }
        val score = affinity.scoreItem(candidate)
        if (score > bestScore && matchesTitleForTopResultPromotion(query, candidate)) {
            bestScore = score
            bestCandidate = candidate
        }
    }
    return bestCandidate ?: nativeTopResult
}
