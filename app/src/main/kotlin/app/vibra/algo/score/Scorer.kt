/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.score

import app.vibra.algo.AlgoMode
import app.vibra.algo.AlgoTuning
import app.vibra.algo.features.LocalAudioFeatures
import app.vibra.algo.features.LyricContextAnalyzer
import app.vibra.algo.features.SongFeatures
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
import app.vibra.algo.session.SessionState
import app.vibra.algo.session.cosine
import app.vibra.algo.session.featureVector
import kotlin.math.abs
import moe.rukamori.archivetune.models.MediaMetadata

/** A song that could be played next. */
data class Candidate(
    val metadata: MediaMetadata,
    /** 1 = first in the list it came from (YouTube's own order), 0 = last. */
    val rankPrior: Double,
    val features: SongFeatures = SongFeatures.NONE,
    /** Added by the engine rather than proposed by YouTube. */
    val extra: Boolean = false,
) {
    val id get() = metadata.id
    val artistIds: List<String> get() = metadata.artists.mapNotNull { it.id }
}

/**
 * [repeatAppetite] is how much the listener wants the same songs again in this moment (0..1): the
 * more they do, the less a song heard lately is held back, though never inside the rest window.
 * [targetEnergy] and [targetBpm] are the moment's learned audio preferences, blended with the
 * live session when both exist.
 */
data class ScoreContext(
    val bucket: Int,
    val now: Long,
    val repeatAppetite: Double = 0.0,
    val targetEnergy: Float? = null,
    val targetBpm: Float? = null,
    val mode: AlgoMode = AlgoMode.DYNAMIC,
)

/** How new a song is to the listener. */
enum class Novelty { KNOWN, KNOWN_ARTIST, NEW }

data class Scored(
    val candidate: Candidate,
    val score: Double,
    val novelty: Novelty,
    /** Similarity to the session on tags alone; null when either side has no tags. */
    val tagSimilarity: Float?,
    /** Not heard in the last days: new to this week's listening, even if the listener knows it. */
    val fresh: Boolean = true,
) {
    val id get() = candidate.id
    val discovery get() = novelty == Novelty.NEW
}

internal const val ARTIST_KNOWN = 0.1

/**
 * One number per candidate. YouTube's own order is one term among the others, so with an empty
 * profile and no tags the result is YouTube's order; every missing piece of data counts as zero.
 */
internal fun score(candidate: Candidate, profile: ProfileView, session: SessionState, context: ScoreContext): Scored {
    val metadata = candidate.metadata
    val artists = candidate.artistIds
    val tags = candidate.features.tags

    val song = profile.affinity(AffinityKind.SONG, metadata.id, context.bucket, context.now)
    val artist =
        artists.maxOfOrNull { profile.affinity(AffinityKind.ARTIST, it, context.bucket, context.now) } ?: 0.0
    val tag =
        if (tags.isEmpty()) 0.0
        else {
            val total = tags.values.sum().toDouble()
            if (total <= 0.0) 0.0
            else tags.entries.sumOf { (name, weight) ->
                profile.affinity(AffinityKind.TAG, name, context.bucket, context.now) * weight
            } / total
        }

    val vector = featureVector(artists, tags)
    val like = cosine(vector, session.liked)
    val dislike = cosine(vector, session.disliked)

    // Blend live session energy/BPM (70%) with per-moment learned preference (30%) when both exist.
    val desiredEnergy =
        when {
            session.energy != null && context.targetEnergy != null ->
                (AlgoTuning.SESSION_AUDIO_SHARE * session.energy + (1.0 - AlgoTuning.SESSION_AUDIO_SHARE) * context.targetEnergy).toFloat()
            else -> session.energy ?: context.targetEnergy
        }
    val energy = candidate.features.energy?.let { own -> desiredEnergy?.let { 1.0 - 2.0 * abs(own - it) } } ?: 0.0

    val desiredBpm =
        when {
            session.bpm != null && context.targetBpm != null ->
                LocalAudioFeatures.blendBpm(context.targetBpm, session.bpm, AlgoTuning.SESSION_AUDIO_SHARE.toFloat())
            else -> session.bpm ?: context.targetBpm
        }
    val bpmMatch =
        candidate.features.bpm?.let { own ->
            desiredBpm?.let { LocalAudioFeatures.octaveBpmMatch(own, it) }
        } ?: 0.0

    val lyricContext = LyricContextAnalyzer.lyricContextMatch(tags, context.bucket)

    val duration =
        when {
            metadata.duration <= 0 -> 0.0
            metadata.duration in 90..420 -> 1.0
            else -> -1.0
        }
    val liked = metadata.liked || song > 0.9
    val known = profile.known(metadata.id) || metadata.liked || metadata.inLibrary != null
    val novelty =
        when {
            known -> Novelty.KNOWN
            artist > ARTIST_KNOWN -> Novelty.KNOWN_ARTIST
            else -> Novelty.NEW
        }
    // Unheard tracks by a loved artist ("bridge discoveries") get a modest lift so deep cuts
    // aren't always buried under already-heard hits that enjoy song + liked bonuses.
    val bridgeBonus = if (novelty == Novelty.KNOWN_ARTIST && artist > 0.0) AlgoTuning.W_BRIDGE_DISCOVERY * artist else 0.0

    // A song heard minutes ago stays out whatever the listener's habits; past that window, someone
    // who likes repeats gets their songs back sooner, and songs intentionally looped this week
    // shed 24h fatigue while still respecting the hard rest window.
    val preset = context.mode.profile()
    val relief = 1.0 - AlgoTuning.REPEAT_RELIEF * context.repeatAppetite.coerceIn(0.0, 1.0)
    val rest = profile.rest(metadata.id, context.now).let { if (it >= 1.0) it else it * relief }
    val loopRelief = profile.voluntaryLoopRelief(metadata.id, context.now).coerceIn(0.0, 1.0)
    val effectiveFatigue = profile.fatigue(metadata.id, context.now) * (1.0 - AlgoTuning.VOLUNTARY_LOOP_MAX_RELIEF * loopRelief)
    val repetition =
        AlgoTuning.W_REST * rest +
            relief * (
                AlgoTuning.W_FATIGUE * effectiveFatigue +
                    AlgoTuning.W_ARTIST_FATIGUE * profile.artistFatigue(artists, context.now) +
                    AlgoTuning.W_SERVED * (if (profile.served(metadata.id, context.now)) 1.0 else 0.0)
            )

    val momentumBoost =
        preset.momentumWeight * profile.songMomentum(metadata.id, context.now) +
            0.5 * preset.momentumWeight * profile.artistMomentum(artists, context.now)

    val total =
        AlgoTuning.W_YT_RANK * candidate.rankPrior +
            AlgoTuning.W_SONG * song +
            AlgoTuning.W_ARTIST * artist +
            AlgoTuning.W_TAG * tag +
            AlgoTuning.W_SESSION_LIKE * like -
            AlgoTuning.W_SESSION_DISLIKE * dislike +
            AlgoTuning.W_ENERGY * energy +
            AlgoTuning.W_BPM * bpmMatch +
            AlgoTuning.W_LYRIC_CONTEXT * lyricContext +
            bridgeBonus +
            momentumBoost +
            AlgoTuning.W_LIKED * (if (liked) 1.0 else 0.0) +
            AlgoTuning.W_DURATION * duration -
            repetition -
            AlgoTuning.W_SKIPPED_NOW * (if (metadata.id in session.skipped) 1.0 else 0.0) -
            AlgoTuning.W_JUST_PLAYED * (if (metadata.id in session.recent) 1.0 else 0.0) -
            AlgoTuning.W_RECENT_ARTIST * (if (artists.any { it in session.recentArtists }) 1.0 else 0.0)

    val sessionTags = session.liked.filterKeys { !it.startsWith("a:") }
    return Scored(
        candidate = candidate,
        score = total,
        novelty = novelty,
        tagSimilarity = if (tags.isEmpty() || sessionTags.isEmpty()) null else cosine(tags, sessionTags),
        fresh = profile.fresh(metadata.id, context.now),
    )
}

/** Scores a list in the order it came, turning positions into the rank prior. */
internal fun scoreAll(
    songs: List<MediaMetadata>,
    features: Map<String, SongFeatures>,
    profile: ProfileView,
    session: SessionState,
    context: ScoreContext,
    extra: Boolean = false,
    prior: (index: Int, size: Int) -> Double = { index, size -> if (size <= 1) 1.0 else 1.0 - index.toDouble() / (size - 1) },
): List<Scored> =
    songs.mapIndexed { index, song ->
        score(
            Candidate(song, prior(index, songs.size), features[song.id] ?: SongFeatures.NONE, extra),
            profile,
            session,
            context,
        )
    }
