/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import app.vibra.algo.AlgoTuning
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import java.util.Random
import java.util.TreeSet
import kotlin.math.ln
import kotlin.math.pow

/** One track that reached the listener's ears in the last days. */
internal data class Play(
    val songId: String,
    val artistIds: List<String>,
    val at: Long,
    val heard: Boolean,
    val voluntary: Boolean = false,
)

/**
 * The last week of plays, kept by time rather than by session, so a song heard before a pause is
 * still remembered after it. Skipped tracks are kept too: they rest like the others, but do not
 * add to how tired a song is.
 */
internal class PlayLog {
    private val plays = ArrayDeque<Play>()
    private val bySong = HashMap<String, ArrayDeque<Play>>()
    // Positions are absolute within the FIFO, even when imports arrive out of timestamp order.
    private val heardByArtist = HashMap<String, ArrayDeque<Long>>()
    private var firstPosition = 0L

    private fun append(play: Play) {
        val position = firstPosition + plays.size
        plays.addLast(play)
        bySong.getOrPut(play.songId) { ArrayDeque(1) }.addLast(play)
        if (play.heard) {
            for (id in play.artistIds) {
                val positions = heardByArtist.getOrPut(id) { ArrayDeque(1) }
                if (positions.lastOrNull() != position) positions.addLast(position)
            }
        }
    }

    private fun evictFirst() {
        val play = plays.removeFirst()
        val song = bySong.getValue(play.songId)
        song.removeFirst()
        if (song.isEmpty()) bySong.remove(play.songId)
        if (play.heard) {
            for (id in play.artistIds) {
                val positions = heardByArtist[id] ?: continue
                if (positions.first() == firstPosition) positions.removeFirst()
                if (positions.isEmpty()) heardByArtist.remove(id)
            }
        }
        firstPosition++
    }

    // A collaboration counts once. Preserve insertion order (including equal timestamps)
    // so the floating-point sum and tie-breaking are identical to a scan of the log.
    private inline fun forArtistPlays(artistIds: List<String>, visit: (Play) -> Unit) {
        var first: ArrayDeque<Long>? = null
        var second: ArrayDeque<Long>? = null
        var union: TreeSet<Long>? = null
        for (id in artistIds) {
            val positions = heardByArtist[id] ?: continue
            when {
                positions === first || positions === second -> continue
                first == null -> first = positions
                second == null -> second = positions
                else -> {
                    if (union == null) union = TreeSet(first).apply { addAll(second) }
                    union.addAll(positions)
                }
            }
        }
        val left = first ?: return
        val right = second
        if (right == null || union != null) {
            for (position in union ?: left) visit(plays[(position - firstPosition).toInt()])
            return
        }
        // Most collaborations have two credited artists. Both positions lists are already sorted.
        var a = 0
        var b = 0
        while (a < left.size || b < right.size) {
            val x = if (a < left.size) left[a] else Long.MAX_VALUE
            val y = if (b < right.size) right[b] else Long.MAX_VALUE
            if (x <= y) a++
            if (y <= x) b++
            visit(plays[(minOf(x, y) - firstPosition).toInt()])
        }
    }

    fun add(play: Play) {
        synchronized(plays) {
            append(play)
            while (plays.isNotEmpty() && play.at - plays.first().at > AlgoTuning.PLAY_LOG_MS) evictFirst()
        }
    }

    fun replace(all: List<Play>) {
        synchronized(plays) {
            reset()
            all.sortedBy { it.at }.forEach(::append)
        }
    }

    private fun reset() {
        plays.clear()
        bySong.clear()
        heardByArtist.clear()
        firstPosition = 0L
    }

    fun clear() = synchronized(plays) { reset() }

    fun lastPlayed(songId: String): Long? = synchronized(plays) { bySong[songId]?.lastOrNull()?.at }

    /** 1 inside the rest window, then fading; 0 for a song not heard in the last hours. */
    fun rest(songId: String, now: Long): Double = restFor(lastPlayed(songId), now)

    /** Every play heard through adds weight that halves each day: one play an hour ago ≈ a third. */
    fun fatigue(songId: String, now: Long): Double {
        var total = 0.0
        synchronized(plays) {
            bySong[songId]?.forEach {
                if (it.heard) total += decay(now - it.at, AlgoTuning.FATIGUE_HALF_LIFE_MS)
            }
        }
        return (AlgoTuning.FATIGUE_PER_PLAY * total).coerceIn(0.0, 1.0)
    }

    /** An artist heard over and over in the last hours, whatever the song. */
    fun artistFatigue(artistIds: List<String>, now: Long): Double {
        if (artistIds.isEmpty()) return 0.0
        var total = 0.0
        synchronized(plays) {
            forArtistPlays(artistIds) { play ->
                total += decay(now - play.at, AlgoTuning.ARTIST_FATIGUE_HALF_LIFE_MS)
            }
        }
        return (AlgoTuning.ARTIST_FATIGUE_PER_PLAY * total).coerceIn(0.0, 1.0)
    }

    /** Not heard in the last [AlgoTuning.FRESH_MS]: it brings something new to today's listening. */
    fun fresh(songId: String, now: Long): Boolean = lastPlayed(songId)?.let { now - it > AlgoTuning.FRESH_MS } ?: true

    /**
     * Short-term momentum (0..1) over the last 7 days: surfaces current obsessions above the flat
     * `tanh()` saturation of long-term affinity. Requires repeated plays so a single play does not spike.
     */
    fun songMomentum(songId: String, now: Long): Double {
        var weighted = 0.0
        synchronized(plays) {
            bySong[songId]?.forEach { play ->
                if (play.heard && now - play.at in 0L..AlgoTuning.PLAY_LOG_MS) {
                    val w = if (play.voluntary) AlgoTuning.VOLUNTARY_PLAY_WEIGHT else 1.0
                    weighted += w * decay(now - play.at, AlgoTuning.MOMENTUM_HALF_LIFE_MS)
                }
            }
        }
        if (weighted < AlgoTuning.MOMENTUM_SONG_MIN_WEIGHT) return 0.0
        val span = (AlgoTuning.MOMENTUM_SONG_SATURATION - 1.0).coerceAtLeast(1.0)
        return ((weighted - 1.0) / span).coerceIn(0.0, 1.0)
    }

    /** Short-term artist momentum (0..1) over the last 7 days. */
    fun artistMomentum(artistIds: List<String>, now: Long): Double {
        if (artistIds.isEmpty()) return 0.0
        var weighted = 0.0
        synchronized(plays) {
            forArtistPlays(artistIds) { play ->
                if (now - play.at in 0L..AlgoTuning.PLAY_LOG_MS) {
                    val w = if (play.voluntary) AlgoTuning.VOLUNTARY_PLAY_WEIGHT else 1.0
                    weighted += w * decay(now - play.at, AlgoTuning.MOMENTUM_HALF_LIFE_MS)
                }
            }
        }
        if (weighted < AlgoTuning.MOMENTUM_ARTIST_MIN_WEIGHT) return 0.0
        val span = (AlgoTuning.MOMENTUM_ARTIST_SATURATION - 1.0).coerceAtLeast(1.0)
        return ((weighted - 1.0) / span).coerceIn(0.0, 1.0)
    }

    /**
     * Relief factor (0..1) applied to 24h fatigue when the listener intentionally loops a song
     * (either >= 2 voluntary picks/replays or >= 3 playlist/heard plays within 7 days).
     * Never bypasses the hard rest window ([AlgoTuning.REST_HARD_MS]).
     */
    fun voluntaryLoopRelief(songId: String, now: Long): Double {
        var score = 0.0
        synchronized(plays) {
            bySong[songId]?.forEach { play ->
                if (play.heard && now - play.at in 0L..AlgoTuning.PLAY_LOG_MS) {
                    val w = if (play.voluntary) 1.0 else AlgoTuning.VOLUNTARY_LOOP_NON_VOLUNTARY_WEIGHT
                    score += w * decay(now - play.at, AlgoTuning.MOMENTUM_HALF_LIFE_MS)
                }
            }
        }
        if (score < AlgoTuning.VOLUNTARY_LOOP_THRESHOLD) return 0.0
        val span = (AlgoTuning.VOLUNTARY_LOOP_SATURATION - AlgoTuning.VOLUNTARY_LOOP_THRESHOLD).coerceAtLeast(0.5)
        return ((score - AlgoTuning.VOLUNTARY_LOOP_THRESHOLD) / span).coerceIn(0.25, 1.0)
    }

    /** Songs with the strongest recent listening momentum over the last 7 days. */
    fun topMomentumSongs(now: Long, limit: Int): List<Pair<String, Double>> {
        if (limit <= 0) return emptyList()
        val totals = HashMap<String, Double>()
        synchronized(plays) {
            plays.forEach { play ->
                if (play.heard && now - play.at in 0L..AlgoTuning.PLAY_LOG_MS) {
                    val w = if (play.voluntary) AlgoTuning.VOLUNTARY_PLAY_WEIGHT else 1.0
                    totals[play.songId] = (totals[play.songId] ?: 0.0) + w * decay(now - play.at, AlgoTuning.MOMENTUM_HALF_LIFE_MS)
                }
            }
        }
        val span = (AlgoTuning.MOMENTUM_SONG_SATURATION - 1.0).coerceAtLeast(1.0)
        return totals.entries
            .asSequence()
            .filter { it.value >= AlgoTuning.MOMENTUM_SONG_MIN_WEIGHT }
            .map { it.key to ((it.value - 1.0) / span).coerceIn(0.0, 1.0) }
            .sortedByDescending { it.second }
            .take(limit)
            .toList()
    }
}

private fun decay(ageMs: Long, halfLifeMs: Long): Double = 2.0.pow(-ageMs.coerceAtLeast(0).toDouble() / halfLifeMs)

internal fun restFor(lastPlayed: Long?, now: Long): Double {
    val age = now - (lastPlayed ?: return 0.0)
    return when {
        age < AlgoTuning.REST_HARD_MS -> 1.0
        age > AlgoTuning.REST_SOFT_MS -> 0.0
        else -> decay(age - AlgoTuning.REST_HARD_MS, AlgoTuning.REST_HALF_LIFE_MS)
    }
}

/**
 * What a play says about wanting the same songs again. Choosing or finishing a song heard in the
 * last days counts for repetition; skipping one the queue brought back, or finishing a song that
 * was not heard lately, counts against it. [stale] tells whether the song was heard in the last days.
 */
internal fun repeatEvidence(outcome: Outcome, source: SignalSource, stale: Boolean): ExploreState {
    val proposed = source == SignalSource.RADIO_YT || source == SignalSource.ENGINE || source == SignalSource.FOR_YOU
    return when {
        outcome == Outcome.REPLAYED -> ExploreState(1.0, 0.0)
        stale && source == SignalSource.USER_PICK && outcome.positive -> ExploreState(1.0, 0.0)
        stale && outcome.positive -> ExploreState(0.5, 0.0)
        stale && proposed && outcome == Outcome.EARLY_SKIP -> ExploreState(0.0, 1.5)
        stale && proposed && (outcome == Outcome.SKIP || outcome == Outcome.QUEUE_REMOVED) -> ExploreState(0.0, 1.0)
        !stale && proposed && outcome == Outcome.COMPLETED -> ExploreState(0.0, 0.5)
        else -> ExploreState.EMPTY
    }
}

/** Before any evidence: most listeners like some repetition, few want only that. */
internal val REPEAT_PRIOR =
    ExploreState(
        AlgoTuning.REPEAT_PRIOR_STRENGTH * AlgoTuning.REPEAT_PRIOR_MEAN,
        AlgoTuning.REPEAT_PRIOR_STRENGTH * (1 - AlgoTuning.REPEAT_PRIOR_MEAN),
    )

/** Share of each batch that must be fresh, for a listener whose appetite for repeats is [appetite]. */
internal fun freshShare(appetite: Double): Double =
    AlgoTuning.FRESH_SHARE_MAX - (AlgoTuning.FRESH_SHARE_MAX - AlgoTuning.FRESH_SHARE_MIN) * appetite.coerceIn(0.0, 1.0)

/**
 * Picks [limit] items out of [weighted], favouring the heavier ones without always taking the same
 * top: a weighted draw without replacement (Efraimidis–Spirakis). Items with no weight are left out.
 */
internal fun <T> rotate(weighted: List<Pair<T, Double>>, limit: Int, random: Random): List<T> =
    weighted.asSequence()
        .filter { it.second > 0.0 }
        .map { (item, weight) -> item to ln(random.nextDouble().coerceAtLeast(1e-12)) / weight }
        .sortedByDescending { it.second }
        .take(limit)
        .map { it.first }
        .toList()
