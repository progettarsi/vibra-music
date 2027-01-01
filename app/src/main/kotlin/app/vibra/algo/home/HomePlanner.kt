/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.home

import androidx.compose.runtime.Immutable
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
import app.vibra.home.HomeShelf
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.models.MediaMetadata

/** A block the engine adds to the Home, drawn with the existing song-list block. */
@Immutable
data class AlgoHomeSection(val kind: Kind, val songs: List<MediaMetadata>) {
    enum class Kind { MOMENT, DISCOVERIES, ROTATION }

    val key get() = "algo_${kind.name.lowercase()}"
}

/**
 * What the engine decided about the Home for one load of the feed. It is computed when the feed
 * arrives and then left alone, so nothing moves while the page is being looked at.
 */
@Immutable
data class AlgoHomePlan(
    /** Feed load identifier this plan belongs to, preventing stale-plan flashes on refresh. */
    val feedId: String? = null,
    /** Hash of (active, mode, resetEpoch) this plan was computed for; null on [EMPTY]. */
    val algoConfigHash: Int? = null,
    /** Score of each shelf the engine ranked; a shelf without a score keeps its place in the feed. */
    val shelfScores: Map<String, Double> = emptyMap(),
    val sections: List<AlgoHomeSection> = emptyList(),
    /** Blended, deduplicated YouTube + Spotify shelves for the first page of this feed load. */
    val blendedShelves: List<HomeShelf> = emptyList(),
    /** All input shelf keys already evaluated by this plan (including shelves dropped by deduplication). */
    val plannedKeys: Set<String> = emptySet(),
) {
    /** The best ranked shelves first, the rest in the order the feed gave them. */
    fun <T> order(shelves: List<T>, key: (T) -> String): List<T> {
        if (shelfScores.isEmpty()) return shelves
        val (ranked, rest) = shelves.partition { key(it) in shelfScores }
        return ranked.sortedByDescending { shelfScores.getValue(key(it)) } + rest
    }

    fun section(kind: AlgoHomeSection.Kind) = sections.firstOrNull { it.kind == kind }

    companion object {
        val EMPTY = AlgoHomePlan()
    }
}

/** How much a feed item is to the listener's taste, from -1 to 1; an item nothing is known about is 0. */
internal fun itemTaste(item: YTItem, profile: ProfileView, bucket: Int, now: Long): Double {
    fun artist(id: String?) = id?.let { profile.affinity(AffinityKind.ARTIST, it, bucket, now) } ?: 0.0
    return when (item) {
        is SongItem ->
            maxOf(profile.affinity(AffinityKind.SONG, item.id, bucket, now), item.artists.maxOfOrNull { artist(it.id) } ?: 0.0)
        is AlbumItem -> item.artists?.maxOfOrNull { artist(it.id) } ?: 0.0
        is ArtistItem -> artist(item.id)
        else -> 0.0
    }
}

/**
 * Scores shelves by their best items: a shelf is as interesting as the few things in it the
 * listener would actually pick, not as its average.
 */
internal fun scoreShelves(
    shelves: List<Pair<String, List<YTItem>>>,
    profile: ProfileView,
    bucket: Int,
    now: Long,
): Map<String, Double> =
    shelves.associate { (key, items) ->
        key to items.bestFourAverage { itemTaste(it, profile, bucket, now) }
    }

/** Same descending summation order as sortedDescending().take(4).average(), with fixed storage. */
internal inline fun <T> List<T>.bestFourAverage(score: (T) -> Double): Double {
    if (isEmpty()) return 0.0
    val best = DoubleArray(minOf(4, size))
    var count = 0
    for (item in this) {
        val value = score(item)
        var at = count
        while (at > 0 && value.compareTo(best[at - 1]) > 0) {
            if (at < best.size) best[at] = best[at - 1]
            at--
        }
        if (at < best.size) best[at] = value
        if (count < best.size) count++
    }
    return best.average()
}
