/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import app.vibra.algo.AlgoTuning
import app.vibra.algo.db.AlgoAffinity
import app.vibra.algo.db.AlgoDao
import app.vibra.algo.db.AlgoExplore
import app.vibra.algo.features.LocalAudioFeatures
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.tanh

internal data class AffinityKey(val kind: Int, val ref: String, val bucket: Int)

/** A row of the explore table that is not a moment of the week: it records a reset. */
private const val RESET_MARK = -1

internal data class AffinityValue(val score: Double, val pos: Double, val neg: Double, val updatedAt: Long)

internal fun applyDelta(old: AffinityValue?, delta: Double, now: Long, halfLifeMs: Long): AffinityValue {
    val base = old?.let { decayed(it.score, now - it.updatedAt, halfLifeMs) } ?: 0.0
    return AffinityValue(
        score = base + delta,
        pos = (old?.pos ?: 0.0) + if (delta > 0) delta else 0.0,
        neg = (old?.neg ?: 0.0) + if (delta < 0) -delta else 0.0,
        updatedAt = maxOf(now, old?.updatedAt ?: now),
    )
}

/** Read side of the profile, so scoring can be tested without a database. */
interface ProfileView {
    /** Taste for a song, artist or tag right now, in -1..1, mixing "always" with the current moment. */
    fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long): Double

    /** The listener has heard this song through before. */
    fun known(songId: String): Boolean

    /** 0 = not heard lately, 1 = played so much recently that it needs a rest. */
    fun fatigue(songId: String, now: Long): Double

    /** 1 = heard in the last minutes (whatever the session), fading to 0 over a few hours. */
    fun rest(songId: String, now: Long): Double = 0.0

    /** 0..1, how much the song's artists were heard in the last hours. */
    fun artistFatigue(artistIds: List<String>, now: Long): Double = 0.0

    /** Not heard in the last days: it freshens the listening even if it is a known song. */
    fun fresh(songId: String, now: Long): Boolean = true

    /** Put in a queue lately without being played: offered again, it would only repeat itself. */
    fun served(songId: String, now: Long): Boolean = false

    /** Short-term momentum (0..1) over the last 7 days for a song currently in heavy rotation. */
    fun songMomentum(songId: String, now: Long): Double = 0.0

    /** Short-term momentum (0..1) over the last 7 days for any of the song's artists. */
    fun artistMomentum(artistIds: List<String>, now: Long): Double = 0.0

    /** Fatigue relief (0..1) for tracks the listener is intentionally replaying over the last week. */
    fun voluntaryLoopRelief(songId: String, now: Long): Double = 0.0
}

/** Where the appetite for repeats of a moment is kept in the explore table, next to its discoveries. */
private const val REPEAT_BUCKET_OFFSET = 100

/** Per-moment preferred energy (0..1) and normalized BPM (0..1), stored in `algo_explore` without migration. */
private const val ENERGY_BUCKET_OFFSET = 200
private const val BPM_BUCKET_OFFSET = 300

/**
 * The taste profile in memory, mirrored to the database. Reads are lock-free from any thread;
 * writes come from the engine's single worker.
 */
class ProfileStore(private val dao: AlgoDao) : ProfileView {
    private val affinities = ConcurrentHashMap<AffinityKey, AffinityValue>()
    private val explore = ConcurrentHashMap<Int, ExploreState>()
    private val plays = PlayLog()
    private val servedAt = ConcurrentHashMap<String, Long>()

    @Volatile
    var loaded = false
        private set

    val size get() = affinities.size

    /** What the library says (likes, saved, playlists, follows); replaced whole when the library changes. */
    @Volatile
    var library = LibraryPrior.EMPTY

    /** The listener asked to start from zero: the history must not be read back in. */
    val wasReset get() = explore.containsKey(RESET_MARK)

    suspend fun load(now: Long) {
        affinities.clear()
        dao.affinities().forEach {
            affinities[AffinityKey(it.kind, it.ref, it.bucket)] = AffinityValue(it.score, it.pos, it.neg, it.updatedAt)
        }
        explore.clear()
        dao.explore().forEach { explore[it.bucket] = ExploreState(it.alpha, it.beta) }
        plays.replace(
            dao.signalsSince(now - AlgoTuning.PLAY_LOG_MS).mapNotNull {
                val outcome = Outcome.of(it.outcome) ?: return@mapNotNull null
                if (!outcome.endsPlay) return@mapNotNull null
                val voluntary = it.source == SignalSource.USER_PICK.code || outcome == Outcome.REPLAYED
                Play(it.songId, listOfNotNull(it.artistId), it.at, heard = outcome.heard, voluntary = voluntary)
            },
        )
        loaded = true
    }

    private fun raw(kind: AffinityKind, ref: String, bucket: Int, now: Long): Double =
        affinities[AffinityKey(kind.code, ref, bucket)]
            ?.let { decayed(it.score, now - it.updatedAt, kind.halfLifeMs) } ?: 0.0

    override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long): Double {
        val always = raw(kind, ref, GLOBAL_BUCKET, now)
        val moment = if (bucket == GLOBAL_BUCKET) 0.0 else raw(kind, ref, bucket, now)
        val standing =
            when (kind) {
                AffinityKind.SONG -> library.songs[ref]
                AffinityKind.ARTIST -> library.artists[ref]
                AffinityKind.TAG -> null
            } ?: 0.0
        return tanh(
            AlgoTuning.GLOBAL_WEIGHT * always + AlgoTuning.BUCKET_WEIGHT * moment + AlgoTuning.LIBRARY_WEIGHT * standing,
        )
    }

    /** Heard through before, or put in the library by the listener: either way, not a discovery. */
    override fun known(songId: String): Boolean =
        (affinities[AffinityKey(AffinityKind.SONG.code, songId, GLOBAL_BUCKET)]?.pos ?: 0.0) >= AlgoTuning.KNOWN_POSITIVE ||
            songId in library.songs

    override fun fatigue(songId: String, now: Long): Double = plays.fatigue(songId, now)

    override fun rest(songId: String, now: Long): Double = plays.rest(songId, now)

    override fun artistFatigue(artistIds: List<String>, now: Long): Double = plays.artistFatigue(artistIds, now)

    override fun fresh(songId: String, now: Long): Boolean = plays.fresh(songId, now)

    override fun served(songId: String, now: Long): Boolean =
        servedAt[songId]?.let { now - it < AlgoTuning.SERVED_MEMORY_MS } ?: false

    override fun songMomentum(songId: String, now: Long): Double = plays.songMomentum(songId, now)

    override fun artistMomentum(artistIds: List<String>, now: Long): Double = plays.artistMomentum(artistIds, now)

    override fun voluntaryLoopRelief(songId: String, now: Long): Double = plays.voluntaryLoopRelief(songId, now)

    /** Top songs currently in heavy listening rotation over the last week. */
    fun topMomentumSongs(now: Long, limit: Int): List<Pair<String, Double>> = plays.topMomentumSongs(now, limit)

    /** Heard in the last days: playing it again is a repeat, not a return. */
    fun stale(songId: String, now: Long): Boolean =
        plays.lastPlayed(songId)?.let { now - it < AlgoTuning.STALE_MS } ?: false

    /** A track ended; [heard] is false for a skip, which rests the song without tiring it. */
    fun notePlay(
        songId: String,
        artistIds: List<String>,
        now: Long,
        heard: Boolean,
        voluntary: Boolean = false,
    ) {
        plays.add(Play(songId, artistIds, now, heard, voluntary))
        servedAt.remove(songId)
    }

    /** Songs just put in a queue by the engine; forgotten once played. */
    fun noteServed(ids: Collection<String>, now: Long) {
        ids.forEach { servedAt[it] = now }
        if (servedAt.size > 2_000) servedAt.entries.removeIf { now - it.value > AlgoTuning.SERVED_MEMORY_MS }
    }

    /** 0..1: how much the listener wants the same songs again in this moment (the mean, not a draw). */
    fun repeatAppetite(bucket: Int): Double {
        val always = explore[REPEAT_BUCKET_OFFSET + GLOBAL_BUCKET] ?: REPEAT_PRIOR
        val moment =
            if (bucket == GLOBAL_BUCKET) ExploreState.EMPTY
            else explore[REPEAT_BUCKET_OFFSET + bucket] ?: ExploreState.EMPTY
        return (always + moment).mean
    }

    suspend fun addRepeat(bucket: Int, evidence: ExploreState, now: Long) {
        if (evidence == ExploreState.EMPTY) return
        val globalKey = REPEAT_BUCKET_OFFSET + GLOBAL_BUCKET
        val always =
            updateExplore(explore[globalKey] ?: REPEAT_PRIOR, evidence, weight = 0.5, forget = AlgoTuning.REPEAT_FORGET)
        explore[globalKey] = always
        val rows = mutableListOf(AlgoExplore(globalKey, always.alpha, always.beta, now))
        if (bucket != GLOBAL_BUCKET) {
            val key = REPEAT_BUCKET_OFFSET + bucket
            val moment = updateExplore(explore[key] ?: ExploreState.EMPTY, evidence, forget = AlgoTuning.REPEAT_FORGET)
            explore[key] = moment
            rows += AlgoExplore(key, moment.alpha, moment.beta, now)
        }
        dao.upsertExplore(rows)
    }

    /** Writes every delta to "always" and to the moment it happened in. */
    suspend fun apply(deltas: List<AffinityDelta>, bucket: Int, now: Long) {
        if (deltas.isEmpty()) return
        val rows = ArrayList<AlgoAffinity>(deltas.size * 2)
        deltas.forEach { delta ->
            val buckets = if (bucket == GLOBAL_BUCKET) intArrayOf(GLOBAL_BUCKET) else intArrayOf(GLOBAL_BUCKET, bucket)
            buckets.forEach { target ->
                val key = AffinityKey(delta.kind.code, delta.ref, target)
                val value = applyDelta(affinities[key], delta.delta, now, delta.kind.halfLifeMs)
                affinities[key] = value
                rows += AlgoAffinity(key.kind, key.ref, key.bucket, value.score, value.pos, value.neg, value.updatedAt)
            }
        }
        dao.upsertAffinities(rows)
    }

    /** The evidence about new music for a moment: what holds always plus what holds then. */
    fun exploreFor(bucket: Int): ExploreState =
        (explore[GLOBAL_BUCKET] ?: explorePrior(0, 0)) +
            (if (bucket == GLOBAL_BUCKET) ExploreState.EMPTY else explore[bucket] ?: ExploreState.EMPTY)

    suspend fun addExplore(bucket: Int, evidence: ExploreState, now: Long) {
        if (evidence == ExploreState.EMPTY) return
        val always = updateExplore(explore[GLOBAL_BUCKET] ?: explorePrior(0, 0), evidence, weight = 0.5)
        explore[GLOBAL_BUCKET] = always
        val rows = mutableListOf(AlgoExplore(GLOBAL_BUCKET, always.alpha, always.beta, now))
        if (bucket != GLOBAL_BUCKET) {
            val moment = updateExplore(explore[bucket] ?: ExploreState.EMPTY, evidence)
            explore[bucket] = moment
            rows += AlgoExplore(bucket, moment.alpha, moment.beta, now)
        }
        dao.upsertExplore(rows)
    }

    /** Preferred energy (0..1) learned for this moment of the week, or null if evidence is still thin. */
    fun preferredEnergy(bucket: Int): Float? =
        preferredNormalized(ENERGY_BUCKET_OFFSET, bucket)?.toFloat()

    /** Preferred tempo (BPM) learned for this moment of the week, or null if evidence is still thin. */
    fun preferredBpm(bucket: Int): Float? =
        preferredNormalized(BPM_BUCKET_OFFSET, bucket)?.let { LocalAudioFeatures.denormalizeBpm(it) }

    private fun preferredNormalized(offset: Int, bucket: Int): Double? {
        val always = explore[offset + GLOBAL_BUCKET] ?: ExploreState.EMPTY
        val moment = if (bucket == GLOBAL_BUCKET) ExploreState.EMPTY else explore[offset + bucket] ?: ExploreState.EMPTY
        // Weight the current moment stronger than the global average once it has evidence.
        val combined =
            ExploreState(
                alpha = 0.4 * always.alpha + moment.alpha,
                beta = 0.4 * always.beta + moment.beta,
            )
        val total = combined.alpha + combined.beta
        return if (total < AlgoTuning.AUDIO_PREF_MIN_WEIGHT) null else combined.mean
    }

    /** Records a positively received track's energy and/or BPM into the global and moment preferences. */
    suspend fun addAudioPreference(bucket: Int, energy: Float?, bpm: Float?, weight: Double, now: Long) {
        if (weight <= 0.0) return
        val rows = ArrayList<AlgoExplore>(4)
        if (energy != null && energy.isFinite()) {
            val e = energy.toDouble().coerceIn(0.0, 1.0)
            rows += updateMetricBucket(ENERGY_BUCKET_OFFSET, bucket, ExploreState(e, 1.0 - e), weight, now)
        }
        if (bpm != null && bpm in LocalAudioFeatures.MIN_VALID_BPM..LocalAudioFeatures.MAX_VALID_BPM) {
            val b = LocalAudioFeatures.normalizeBpm(bpm)
            rows += updateMetricBucket(BPM_BUCKET_OFFSET, bucket, ExploreState(b, 1.0 - b), weight, now)
        }
        if (rows.isNotEmpty()) dao.upsertExplore(rows)
    }

    private fun updateMetricBucket(
        offset: Int,
        bucket: Int,
        evidence: ExploreState,
        weight: Double,
        now: Long,
    ): List<AlgoExplore> {
        val out = ArrayList<AlgoExplore>(2)
        val globalKey = offset + GLOBAL_BUCKET
        val always =
            updateExplore(
                explore[globalKey] ?: ExploreState.EMPTY,
                evidence,
                weight = weight * 0.5,
                forget = AlgoTuning.AUDIO_PREF_FORGET,
            )
        explore[globalKey] = always
        out += AlgoExplore(globalKey, always.alpha, always.beta, now)
        if (bucket != GLOBAL_BUCKET) {
            val key = offset + bucket
            val moment =
                updateExplore(
                    explore[key] ?: ExploreState.EMPTY,
                    evidence,
                    weight = weight,
                    forget = AlgoTuning.AUDIO_PREF_FORGET,
                )
            explore[key] = moment
            out += AlgoExplore(key, moment.alpha, moment.beta, now)
        }
        return out
    }

    /**
     * How far the profile can be trusted, 0..1. With few known songs "never heard" describes
     * nearly everything, so rules about discoveries are relaxed until the profile has grown.
     *
     * Imported library songs bootstrap familiarity up to [AlgoTuning.LIBRARY_CONFIDENCE_CAP],
     * while full confidence requires real listening feedback so an imported library never locks
     * out exploration on day one.
     */
    fun confidence(): Double {
        val heard = affinities.entries.count {
            it.key.kind == AffinityKind.SONG.code && it.key.bucket == GLOBAL_BUCKET && it.value.pos >= AlgoTuning.KNOWN_POSITIVE
        }
        val listeningConfidence = (heard / AlgoTuning.CONFIDENT_KNOWN_SONGS).coerceIn(0.0, 1.0)
        val libraryConfidence =
            (library.songs.size / AlgoTuning.CONFIDENT_LIBRARY_SONGS)
                .coerceIn(0.0, AlgoTuning.LIBRARY_CONFIDENCE_CAP)
        return maxOf(listeningConfidence, libraryConfidence)
    }

    /** Strongest entries of a kind, for the Home planner and the inspector. */
    fun top(kind: AffinityKind, bucket: Int, limit: Int, now: Long): List<Pair<String, Double>> =
        (affinities.keys.asSequence().filter { it.kind == kind.code && it.bucket == GLOBAL_BUCKET }.map { it.ref } +
            when (kind) {
                AffinityKind.SONG -> library.songs.keys.asSequence()
                AffinityKind.ARTIST -> library.artists.keys.asSequence()
                AffinityKind.TAG -> emptySequence()
            })
            .distinct()
            .map { it to affinity(kind, it, bucket, now) }
            .filter { it.second > 0.0 }
            .sortedByDescending { it.second }
            .take(limit)
            .toList()

    /** Songs that mattered once and have faded: their positive history is much larger than their score now. */
    fun faded(limit: Int, now: Long): List<String> =
        affinities.entries
            .asSequence()
            .filter {
                it.key.kind == AffinityKind.SONG.code &&
                    it.key.bucket == GLOBAL_BUCKET &&
                    it.value.pos >= 4.0 &&
                    plays.rest(it.key.ref, now) < 0.5
            }
            .map { it.key.ref to decayed(it.value.score, now - it.value.updatedAt, AffinityKind.SONG.halfLifeMs) }
            .filter { it.second in 0.2..1.5 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
            .toList()

    suspend fun replace(rows: List<AlgoAffinity>, exploreRows: List<AlgoExplore>) {
        rows.chunked(500).forEach { dao.upsertAffinities(it) }
        dao.upsertExplore(exploreRows)
        rows.forEach {
            affinities[AffinityKey(it.kind, it.ref, it.bucket)] = AffinityValue(it.score, it.pos, it.neg, it.updatedAt)
        }
        exploreRows.forEach { explore[it.bucket] = ExploreState(it.alpha, it.beta) }
    }

    suspend fun clear() {
        dao.clearProfile()
        affinities.clear()
        explore.clear()
        // Kept in the database so that it travels with it and disappears when a backup replaces it.
        explore[RESET_MARK] = ExploreState.EMPTY
        dao.upsertExplore(listOf(AlgoExplore(RESET_MARK, 0.0, 0.0, System.currentTimeMillis())))
        plays.clear()
        servedAt.clear()
    }
}
