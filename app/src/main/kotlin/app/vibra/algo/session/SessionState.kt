/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.session

import app.vibra.algo.AlgoTuning
import app.vibra.algo.features.LocalAudioFeatures
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import kotlin.math.pow
import kotlin.math.sqrt

/** What happened to one track, in the terms the session cares about. */
data class SessionEvent(
    val songId: String,
    val artistIds: List<String>,
    val vector: Map<String, Float>,
    val energy: Float?,
    val outcome: Outcome,
    val source: SignalSource,
    val discovery: Boolean,
    val at: Long,
    val bpm: Float? = null,
)

/**
 * The last minutes of listening. It outweighs the long-term profile: what was accepted and
 * rejected just now says more about the present mood than months of history.
 */
data class SessionState(
    val id: Long = 0,
    val lastAt: Long = 0,
    val liked: Map<String, Float> = emptyMap(),
    val disliked: Map<String, Float> = emptyMap(),
    val energy: Float? = null,
    val bpm: Float? = null,
    val skipStreak: Int = 0,
    val radioSkipStreak: Int = 0,
    val discoveryAccepted: Int = 0,
    val discoverySkips: Int = 0,
    val familiarSkips: Int = 0,
    val discoveryCooldown: Int = 0,
    val accepted: Int = 0,
    val skipped: Set<String> = emptySet(),
    val completed: Set<String> = emptySet(),
    val recent: List<String> = emptyList(),
    val recentArtists: List<String> = emptyList(),
    val bestAccepted: String? = null,
)

private const val ARTIST_PREFIX = "a:"

/** A song as a sparse vector: its tags plus one axis per artist, so artists count even without tags. */
internal fun featureVector(artistIds: List<String>, tags: Map<String, Float>): Map<String, Float> =
    if (artistIds.isEmpty()) tags
    else buildMap(tags.size + artistIds.size) {
        putAll(tags)
        artistIds.forEach { put(ARTIST_PREFIX + it, 1f) }
    }

internal fun cosine(a: Map<String, Float>, b: Map<String, Float>): Float {
    if (a.isEmpty() || b.isEmpty()) return 0f
    val (small, large) = if (a.size <= b.size) a to b else b to a
    var dot = 0f
    small.forEach { (key, value) -> large[key]?.let { dot += value * it } }
    if (dot == 0f) return 0f
    val norm = sqrt(a.values.sumOf { (it * it).toDouble() }) * sqrt(b.values.sumOf { (it * it).toDouble() })
    return if (norm <= 0.0) 0f else (dot / norm).toFloat().coerceIn(-1f, 1f)
}

private fun Map<String, Float>.scaled(factor: Float): Map<String, Float> =
    if (factor >= 0.999f) this else mapValues { it.value * factor }

private fun blend(base: Map<String, Float>, sample: Map<String, Float>, alpha: Float): Map<String, Float> {
    if (sample.isEmpty()) return base
    val out = HashMap<String, Float>(base.size + sample.size)
    base.forEach { (key, value) -> out[key] = value * (1 - alpha) }
    sample.forEach { (key, value) -> out[key] = (out[key] ?: 0f) + value * alpha }
    return out.entries
        .filter { it.value >= 0.01f }
        .sortedByDescending { it.value }
        .take(AlgoTuning.SESSION_VECTOR_SIZE)
        .associate { it.key to it.value }
}

internal fun reduce(state: SessionState, event: SessionEvent): SessionState {
    val idle = event.at - state.lastAt
    // A long pause starts a new session: the mood of this morning says little about tonight.
    val base =
        if (state.lastAt == 0L || idle > AlgoTuning.SESSION_IDLE_MS) SessionState(id = event.at)
        else state
    val fade =
        if (base.lastAt == 0L || idle <= 0) 1f
        else 2.0.pow(-idle.toDouble() / AlgoTuning.SESSION_HALF_LIFE_MS).toFloat()
    val liked = base.liked.scaled(fade)
    val disliked = base.disliked.scaled(fade)
    val endsPlay =
        event.outcome != Outcome.LIKED && event.outcome != Outcome.UNLIKED && event.outcome != Outcome.QUEUE_REMOVED
    val skip = event.outcome == Outcome.SKIP || event.outcome == Outcome.EARLY_SKIP
    val positive = event.outcome.positive
    val negative = event.outcome.negative

    var next = base.copy(lastAt = event.at, liked = liked, disliked = disliked)
    if (positive) {
        next = next.copy(
            liked = blend(liked, event.vector, AlgoTuning.SESSION_ALPHA),
            energy = event.energy?.let { e -> base.energy?.let { it + (e - it) * AlgoTuning.SESSION_ALPHA } ?: e }
                ?: base.energy,
            bpm = event.bpm?.takeIf { it in LocalAudioFeatures.MIN_VALID_BPM..LocalAudioFeatures.MAX_VALID_BPM }
                ?.let { LocalAudioFeatures.blendBpm(base.bpm, it, AlgoTuning.SESSION_ALPHA) }
                ?: base.bpm,
            skipStreak = 0,
            radioSkipStreak = 0,
            discoveryAccepted = if (event.discovery) (base.discoveryAccepted + 1).coerceAtMost(5) else base.discoveryAccepted,
            discoverySkips = if (event.discovery) 0 else base.discoverySkips,
            familiarSkips = if (!event.discovery) 0 else base.familiarSkips,
            accepted = base.accepted + 1,
            completed = if (endsPlay) base.completed + event.songId else base.completed,
            skipped = base.skipped - event.songId,
            bestAccepted = event.songId,
        )
    } else if (negative) {
        val discoverySkips = base.discoverySkips + if (skip && event.discovery) 1 else 0
        val pause = discoverySkips >= 2
        next = next.copy(
            disliked = blend(disliked, event.vector, AlgoTuning.SESSION_ALPHA),
            skipStreak = base.skipStreak + if (skip) 1 else 0,
            radioSkipStreak = base.radioSkipStreak + if (skip && event.source == SignalSource.RADIO_YT) 1 else 0,
            discoveryAccepted = if (skip && event.discovery) 0 else base.discoveryAccepted,
            discoverySkips = if (pause) 0 else discoverySkips,
            familiarSkips =
                if (skip && !event.discovery && event.source != SignalSource.USER_PICK) (base.familiarSkips + 1).coerceAtMost(5)
                else base.familiarSkips,
            discoveryCooldown = if (pause) AlgoTuning.DISCOVERY_COOLDOWN_TRACKS + 1 else base.discoveryCooldown,
            skipped = base.skipped + event.songId,
        )
    }
    if (endsPlay) {
        next = next.copy(
            recent = (base.recent + event.songId).takeLast(AlgoTuning.SESSION_RECENT),
            // Three tracks back, flattened: an artist heard just now should not come straight back.
            recentArtists = (base.recentArtists + event.artistIds).takeLast(6),
            discoveryCooldown = (next.discoveryCooldown - 1).coerceAtLeast(0),
        )
    }
    return next
}
