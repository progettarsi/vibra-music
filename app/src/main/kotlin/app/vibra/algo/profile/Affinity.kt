/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import app.vibra.algo.AlgoTuning
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import kotlin.math.pow

enum class AffinityKind(val code: Int, val halfLifeMs: Long) {
    SONG(0, AlgoTuning.SONG_HALF_LIFE_MS),
    ARTIST(1, AlgoTuning.ARTIST_HALF_LIFE_MS),
    TAG(2, AlgoTuning.TAG_HALF_LIFE_MS),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

data class AffinityDelta(val kind: AffinityKind, val ref: String, val delta: Double)

/** A score fades by half every half-life, so old habits lose to recent ones without any cleanup job. */
internal fun decayed(score: Double, elapsedMs: Long, halfLifeMs: Long): Double =
    if (elapsedMs <= 0 || score == 0.0) score else score * 2.0.pow(-elapsedMs.toDouble() / halfLifeMs)

/** How much one outcome moves the score of the song it happened to. */
internal fun outcomeDelta(outcome: Outcome, source: SignalSource, playedFraction: Double = 0.0): Double =
    when (outcome) {
        Outcome.COMPLETED -> if (source == SignalSource.USER_PICK) 1.3 else 1.0
        Outcome.REPLAYED -> 1.5
        Outcome.PARTIAL -> if (playedFraction >= 0.3) 0.2 else 0.0
        Outcome.SKIP -> -0.6
        // Leaving a song one chose is usually a mis-tap or a change of mind, not a verdict.
        Outcome.EARLY_SKIP -> if (source == SignalSource.USER_PICK) -0.3 else -1.0
        Outcome.QUEUE_REMOVED -> -0.8
        Outcome.LIKED -> 3.0
        Outcome.UNLIKED -> -2.0
    }

/** A song's outcome also says something, more quietly, about its artists and its tags. */
internal fun deltasFor(
    songId: String,
    artistIds: List<String>,
    tags: Map<String, Float>,
    delta: Double,
): List<AffinityDelta> {
    if (delta == 0.0) return emptyList()
    return buildList {
        add(AffinityDelta(AffinityKind.SONG, songId, delta))
        artistIds.distinct().forEach { add(AffinityDelta(AffinityKind.ARTIST, it, delta * AlgoTuning.ARTIST_SHARE)) }
        tags.forEach { (tag, weight) ->
            add(AffinityDelta(AffinityKind.TAG, tag, delta * AlgoTuning.TAG_SHARE * weight.coerceIn(0f, 1f)))
        }
    }
}
