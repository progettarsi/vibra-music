/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import app.vibra.algo.AlgoTuning
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import java.util.Random
import kotlin.math.ln
import kotlin.math.pow

/** One track that reached the listener's ears in the last days. */
internal data class Play(val songId: String, val artistIds: List<String>, val at: Long, val heard: Boolean)

/**
 * The last week of plays, kept by time rather than by session, so a song heard before a pause is
 * still remembered after it. Skipped tracks are kept too: they rest like the others, but do not
 * add to how tired a song is.
 */
internal class PlayLog {
    private val plays = ArrayDeque<Play>()

    fun add(play: Play) {
        synchronized(plays) {
            plays.addLast(play)
            while (plays.isNotEmpty() && play.at - plays.first().at > AlgoTuning.PLAY_LOG_MS) plays.removeFirst()
        }
    }

    fun replace(all: List<Play>) {
        synchronized(plays) {
            plays.clear()
            all.sortedBy { it.at }.forEach { plays.addLast(it) }
        }
    }

    fun clear() = synchronized(plays) { plays.clear() }

    fun lastPlayed(songId: String): Long? = synchronized(plays) { plays.lastOrNull { it.songId == songId }?.at }

    /** 1 inside the rest window, then fading; 0 for a song not heard in the last hours. */
    fun rest(songId: String, now: Long): Double = restFor(lastPlayed(songId), now)

    /** Every play heard through adds weight that halves each day: one play an hour ago ≈ a third. */
    fun fatigue(songId: String, now: Long): Double {
        var total = 0.0
        synchronized(plays) {
            plays.forEach {
                if (it.songId == songId && it.heard) total += decay(now - it.at, AlgoTuning.FATIGUE_HALF_LIFE_MS)
            }
        }
        return (AlgoTuning.FATIGUE_PER_PLAY * total).coerceIn(0.0, 1.0)
    }

    /** An artist heard over and over in the last hours, whatever the song. */
    fun artistFatigue(artistIds: List<String>, now: Long): Double {
        if (artistIds.isEmpty()) return 0.0
        var total = 0.0
        synchronized(plays) {
            plays.forEach { play ->
                if (play.heard && play.artistIds.any { it in artistIds }) {
                    total += decay(now - play.at, AlgoTuning.ARTIST_FATIGUE_HALF_LIFE_MS)
                }
            }
        }
        return (AlgoTuning.ARTIST_FATIGUE_PER_PLAY * total).coerceIn(0.0, 1.0)
    }

    /** Not heard in the last [AlgoTuning.FRESH_MS]: it brings something new to today's listening. */
    fun fresh(songId: String, now: Long): Boolean = lastPlayed(songId)?.let { now - it > AlgoTuning.FRESH_MS } ?: true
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
