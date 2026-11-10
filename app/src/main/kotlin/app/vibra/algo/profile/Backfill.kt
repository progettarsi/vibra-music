/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import app.vibra.algo.AlgoTuning
import app.vibra.algo.db.AlgoAffinity
import app.vibra.algo.db.AlgoExplore
import app.vibra.algo.db.HistoryPlay
import app.vibra.algo.db.LikedSongRef
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import java.time.ZoneId

internal class BackfillResult(val affinities: List<AlgoAffinity>, val explore: List<AlgoExplore>)

/**
 * Builds a first profile from the listening history the app already keeps, so an existing library
 * does not start from nothing. The history only holds plays that passed the history threshold, so
 * it carries no skips: it can say what was liked, not what was rejected.
 */
internal fun backfill(
    plays: List<HistoryPlay>,
    artists: Map<String, List<String>>,
    liked: List<LikedSongRef>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): BackfillResult {
    val values = HashMap<AffinityKey, AffinityValue>()

    fun add(kind: AffinityKind, ref: String, bucket: Int, delta: Double, at: Long) {
        val key = AffinityKey(kind.code, ref, bucket)
        values[key] = applyDelta(values[key], delta, at, kind.halfLifeMs)
    }

    fun addSong(songId: String, bucket: Int, delta: Double, at: Long) {
        deltasFor(songId, artists[songId].orEmpty(), emptyMap(), delta).forEach {
            add(it.kind, it.ref, GLOBAL_BUCKET, it.delta, at)
            if (bucket != GLOBAL_BUCKET) add(it.kind, it.ref, bucket, it.delta, at)
        }
    }

    val recentSongs = HashSet<String>()
    var recentPlays = 0
    plays.forEach { play ->
        val at = historyInstant(play.timestamp, zone).coerceAtMost(now)
        val durationMs = play.duration * 1_000L
        val fraction = if (durationMs > 0) play.playTime.toDouble() / durationMs else 0.0
        val outcome =
            if (fraction >= AlgoTuning.COMPLETE_FRACTION || (durationMs <= 0 && play.playTime >= AlgoTuning.COMPLETE_MS))
                Outcome.COMPLETED
            else Outcome.PARTIAL
        addSong(play.songId, bucketOf(historyWallClock(play.timestamp)), outcomeDelta(outcome, SignalSource.OTHER, fraction), at)
        if (now - at <= 60 * AlgoTuning.DAY_MS) {
            recentPlays++
            recentSongs += play.songId
        }
    }
    liked.forEach { song ->
        val at = song.likedDate?.let { historyInstant(it, zone) }?.coerceAtMost(now) ?: now
        addSong(song.id, GLOBAL_BUCKET, outcomeDelta(Outcome.LIKED, SignalSource.OTHER), at)
    }

    val prior = explorePrior(recentSongs.size, recentPlays)
    return BackfillResult(
        affinities = values.map { (key, value) ->
            AlgoAffinity(key.kind, key.ref, key.bucket, value.score, value.pos, value.neg, value.updatedAt)
        },
        explore = listOf(AlgoExplore(GLOBAL_BUCKET, prior.alpha, prior.beta, now)),
    )
}
