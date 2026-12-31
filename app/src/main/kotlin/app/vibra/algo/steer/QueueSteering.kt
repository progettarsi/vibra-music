/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.steer

import androidx.media3.common.MediaItem
import app.vibra.algo.AlgoEngine
import app.vibra.algo.AlgoTuning
import app.vibra.algo.features.SongFeatures
import app.vibra.algo.profile.bucketOf
import app.vibra.algo.profile.dynamicDiscoveryShare
import app.vibra.algo.profile.freshShare
import app.vibra.algo.score.Candidate
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.Scored
import app.vibra.algo.score.curate
import app.vibra.algo.score.mix
import app.vibra.algo.score.rerank
import app.vibra.algo.score.score
import app.vibra.algo.score.scoreAll
import app.vibra.algo.session.SessionState
import app.vibra.algo.session.featureVector
import app.vibra.algo.signal.AlgoOrigin
import app.vibra.algo.signal.QueueKind
import app.vibra.playback.ProgressivePlayer
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataAt
import java.util.IdentityHashMap
import java.util.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.queues.Queue

/**
 * Applies the engine to the automatic queue: it curates each page YouTube proposes before it is
 * queued, and re-orders what is already queued after every track.
 *
 * It never touches what the listener queued by hand, the current track or the one right after it,
 * and it only acts on radios and on the engine's own queue.
 */
class QueueSteering internal constructor(private val engine: AlgoEngine) {
    private val random = Random()
    private var rerankJob: Job? = null

    /**
     * Optional lightweight Auto DJ F3 tie-breaker (`0.00..0.10`) using cached Room `dj_track_profile`
     * BPM + Camelot/Chroma compatibility against the next-up anchor track (`rows[index + 1]`).
     */
    @Volatile
    var djCompatibilityLookup: (suspend (anchorMediaId: String, candidateIds: List<String>) -> Map<String, Double>)? = null

    /**
     * Optional P2 multi-step Auto DJ playlist lookahead (3–5 upcoming tracks) using cached Room
     * `dj_track_profile` rows (`< 1 ms`, zero audio decode). Returns a strict permutation of
     * `candidates.indices`, or `null` when unchanged/disabled.
     */
    @Volatile
    var djPlaylistLookahead: (
        suspend (
            anchorMediaId: String,
            previousArtists: List<String>,
            candidates: List<app.vibra.dj.LookaheadCandidate>,
        ) -> List<Int>?
    )? = null

    /**
     * Curates the songs YouTube proposes for a radio. [queued] are the ids already in the queue, so
     * the engine's own additions never duplicate them. Returns [items] untouched when the engine
     * cannot answer in time: a late queue is worse than an uncurated one.
     */
    suspend fun curatePage(
        items: List<MediaItem>,
        queued: Set<String>,
        seed: MediaMetadata? = null,
    ): List<MediaItem> {
        if (items.isEmpty()) return items
        val songs = List(items.size) { items.metadataAt(it) ?: return items }
        val curated = curated(songs, queued, seed) ?: return items
        return curated.lazyMediaItems { it }
    }

    /** Curates the first page of a radio, leaving the song the listener tapped where it is. */
    suspend fun curateInitial(status: Queue.Status, queued: Set<String> = emptySet()): Queue.Status {
        val items = status.items
        if (items.size < 3) return status
        val index = status.mediaItemIndex.coerceIn(items.indices)
        val songs = List(items.size) { items.metadataAt(it) ?: return status }
        val head = songs.subList(0, index + 1)
        val tail = curated(songs.subList(index + 1, songs.size), queued + head.map { it.id }, seed = songs[index])
            ?: return status
        return status.copy(items = (head + tail).lazyMediaItems { it })
    }

    private suspend fun curated(
        songs: List<MediaMetadata>,
        queued: Set<String>,
        seed: MediaMetadata?,
    ): List<MediaMetadata>? {
        if (songs.isEmpty()) return songs
        return withTimeoutOrNull(AlgoTuning.CURATE_TIMEOUT_MS) {
            withContext(Dispatchers.Default) {
                engine.awaitReady()
                val now = System.currentTimeMillis()
                val bucket = bucketOf(now)
                val exclude = queued + songs.map { it.id }
                val extras = engine.pool.extras(exclude, bucket, now, limit = 40)
                val features = engine.features.loadFor(songs + extras.map { it.first } + listOfNotNull(seed))
                val session = sessionFor(engine.session, seed, seed?.id?.let(features::get))
                val appetite = engine.profile.repeatAppetite(bucket)
                val mode = engine.currentMode
                val context =
                    ScoreContext(
                        bucket = bucket,
                        now = now,
                        repeatAppetite = appetite,
                        targetEnergy = engine.profile.preferredEnergy(bucket),
                        targetBpm = engine.profile.preferredBpm(bucket),
                        mode = mode,
                    )
                val page = scoreAll(songs, features, engine.profile, session, context)
                val own =
                    scoreAll(extras.map { it.first }, features, engine.profile, session, context, extra = true) { index, _ ->
                        extras[index].second
                    }
                val explore = engine.profile.exploreFor(bucket)
                val rawResult =
                    curate(
                        page = page,
                        extras = own,
                        discoveryShare = dynamicDiscoveryShare(explore, session, appetite, random, mode = mode),
                        confidence = engine.profile.confidence(),
                        session = session,
                        freshShare = freshShare(appetite),
                        mode = mode,
                    )
                val result =
                    applyDjLookahead(
                        anchorId = seed?.id,
                        previousArtists = seed?.artists?.mapNotNull { it.id }.orEmpty(),
                        arranged = rawResult,
                    )
                engine.pool.markServed(result.filter { it.candidate.extra }.map { it.id }, now)
                engine.profile.noteServed(result.map { it.id }, now)
                result.map {
                    val origin = if (it.candidate.extra) AlgoOrigin.ENGINE else AlgoOrigin.RADIO
                    if (it.candidate.metadata.algoOrigin == origin) it.candidate.metadata
                    else it.candidate.metadata.copy(algoOrigin = origin)
                }
            }
        }
    }

    /**
     * What to do once a track has ended and its outcome is known: restart a radio the listener
     * keeps skipping, or bring forward the queued songs that fit what was just accepted.
     */
    fun afterTransition(
        player: ProgressivePlayer,
        scope: CoroutineScope,
        canApply: () -> Boolean,
        reseed: (seedId: String?) -> Unit,
    ) {
        rerankJob?.cancel()
        rerankJob =
            scope.launch {
                engine.lastSignal.join()
                if (!canApply()) return@launch
                val session = engine.session
                val kind = engine.signals.queueKind
                if (kind != QueueKind.LIST && session.radioSkipStreak >= AlgoTuning.RESEED_SKIP_STREAK) {
                    engine.clearRadioSkipStreak()
                    reseed(session.bestAccepted)
                    return@launch
                }
                rerankUpcoming(player, session, canApply)
            }
    }

    private suspend fun rerankUpcoming(player: ProgressivePlayer, session: SessionState, canApply: () -> Boolean) {
        val queue = player.queue
        val revision = queue.content.revision
        val rows = queue.rows
        val from = queue.index + 2
        if (queue.content.shuffled || from >= rows.size) return
        val eligible =
            rows.subList(from, minOf(rows.size, from + AlgoTuning.RERANK_WINDOW))
                .filter { it.metadata.algoOrigin != AlgoOrigin.NONE && !it.metadata.userQueued }
        if (eligible.size < 3) return
        val before = rows.getOrNull(from - 1)?.metadata?.artists?.mapNotNull { it.id }.orEmpty()
        val anchorId = rows.getOrNull(from - 1)?.metadata?.id

        val order =
            withContext(Dispatchers.Default) {
                val now = System.currentTimeMillis()
                val songs = eligible.map { it.metadata }
                val features = engine.features.loadFor(songs)
                val bucket = bucketOf(now)
                val context =
                    ScoreContext(
                        bucket = bucket,
                        now = now,
                        repeatAppetite = engine.profile.repeatAppetite(bucket),
                        targetEnergy = engine.profile.preferredEnergy(bucket),
                        targetBpm = engine.profile.preferredBpm(bucket),
                        mode = engine.currentMode,
                    )
                val rawScored = scoreAll(songs, features, engine.profile, session, context)
                val uidOf = IdentityHashMap<Scored, Long>()
                val lookahead = djPlaylistLookahead
                val finalOrdered =
                    if (lookahead != null && anchorId != null) {
                        rawScored.forEachIndexed { index, item -> uidOf[item] = eligible[index].uid }
                        val arranged = rerank(rawScored, before)
                        applyDjLookahead(anchorId, before, arranged)
                    } else {
                        val djBonuses =
                            if (anchorId != null) {
                                try {
                                    djCompatibilityLookup?.invoke(anchorId, songs.map { it.id }).orEmpty()
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    emptyMap()
                                }
                            } else {
                                emptyMap()
                            }
                        val scored =
                            if (djBonuses.isEmpty()) {
                                rawScored
                            } else {
                                rawScored.map { item ->
                                    val bonus = djBonuses[item.id]?.coerceIn(0.0, 0.10) ?: 0.0
                                    if (bonus > 0.0) item.copy(score = item.score + bonus) else item
                                }
                            }
                        scored.forEachIndexed { index, item -> uidOf[item] = eligible[index].uid }
                        rerank(scored, before)
                    }
                finalOrdered.map { uidOf.getValue(it) }
            }
        val current = eligible.map { it.uid }
        // Re-ordering makes the player drop what it had buffered ahead, so a change that only
        // touches the far end of the queue is not worth applying.
        if (order.take(AlgoTuning.RERANK_HEAD) == current.take(AlgoTuning.RERANK_HEAD)) return
        if (!canApply()) return
        player.reorderUpcoming(revision, order)
    }

    private suspend fun applyDjLookahead(
        anchorId: String?,
        previousArtists: List<String>,
        arranged: List<Scored>,
    ): List<Scored> {
        val lookahead = djPlaylistLookahead ?: return arranged
        if (anchorId == null || arranged.size < app.vibra.dj.DjPlaylistLookahead.MIN_HORIZON) return arranged
        val candidates =
            arranged.map { item ->
                app.vibra.dj.LookaheadCandidate(
                    mediaId = item.id,
                    baseScore = item.score,
                    artistIds = item.candidate.artistIds,
                    discovery = item.discovery,
                )
            }
        val indices =
            try {
                lookahead(anchorId, previousArtists, candidates)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            } ?: return arranged
        if (indices.size != arranged.size) return arranged
        val seen = BooleanArray(arranged.size)
        for (idx in indices) {
            if (idx !in arranged.indices || seen[idx]) return arranged
            seen[idx] = true
        }
        return List(indices.size) { arranged[indices[it]] }
    }

    /**
     * Picks the next songs of the engine's own queue: the listener's songs for this moment, old
     * favourites, what the engine found and what YouTube recommends ([proposals]), mixed by the
     * current session. A little chance keeps two presses of play from giving the same queue.
     */
    suspend fun forYou(
        proposals: List<MediaMetadata>,
        exclude: Set<String>,
        size: Int,
        markServed: Boolean = true,
    ): List<MediaMetadata> =
        withContext(Dispatchers.Default) {
            engine.awaitReady()
            val now = System.currentTimeMillis()
            val bucket = bucketOf(now)
            val own = engine.pool.extras(exclude, bucket, now, limit = 80)
            val old = engine.pool.faded(now, 20).map { it to 0.45 }
            val offered =
                proposals.mapIndexed { index, song -> song to 0.8 - 0.6 * index / proposals.size.coerceAtLeast(1) }
            val all =
                (own + old + offered).filter { it.first.id !in exclude && !it.first.isPodcast }.distinctBy { it.first.id }
            if (all.isEmpty()) return@withContext emptyList()
            val features = engine.features.loadFor(all.map { it.first })
            val session = engine.session
            val appetite = engine.profile.repeatAppetite(bucket)
            val mode = engine.currentMode
            val preset = mode.profile()
            val context =
                ScoreContext(
                    bucket = bucket,
                    now = now,
                    repeatAppetite = appetite,
                    targetEnergy = engine.profile.preferredEnergy(bucket),
                    targetBpm = engine.profile.preferredBpm(bucket),
                    mode = mode,
                )
            val scored =
                all.map { (song, prior) ->
                    score(
                        Candidate(
                            song,
                            prior + random.nextDouble() * preset.forYouJitter,
                            features[song.id] ?: SongFeatures.NONE,
                            extra = true,
                        ),
                        engine.profile,
                        session,
                        context,
                    )
                }
            val explore = engine.profile.exploreFor(bucket)
            val picked =
                mix(
                    candidates = scored,
                    size = size,
                    discoveryShare = dynamicDiscoveryShare(explore, session, appetite, random, mode = mode),
                    confidence = engine.profile.confidence(),
                    session = session,
                    previousArtists = session.recentArtists.takeLast(2),
                    freshShare = freshShare(appetite),
                    mode = mode,
                )
            if (markServed) {
                engine.pool.markServed(picked.map { it.id }, now)
                engine.profile.noteServed(picked.map { it.id }, now)
            }
            picked.map { it.candidate.metadata.copy(algoOrigin = AlgoOrigin.FOR_YOU) }
        }

    suspend fun markForYouServed(tracks: List<MediaMetadata>) {
        if (tracks.isEmpty()) return
        withContext(Dispatchers.Default) {
            engine.awaitReady()
            val now = System.currentTimeMillis()
            val ids = tracks.map { it.id }
            engine.pool.markServed(ids, now)
            engine.profile.noteServed(ids, now)
        }
    }

    /** With nothing accepted yet, the song the radio started from stands in for the mood, energy, and tempo. */
    private fun sessionFor(session: SessionState, seed: MediaMetadata?, seedFeatures: SongFeatures?): SessionState {
        if (seed == null) return session
        val seedTags = seedFeatures?.tags.orEmpty()
        return session.copy(
            liked = if (session.liked.isNotEmpty()) session.liked else featureVector(seed.artists.mapNotNull { it.id }, seedTags),
            energy = session.energy ?: seedFeatures?.energy,
            bpm = session.bpm ?: seedFeatures?.bpm,
        )
    }
}
