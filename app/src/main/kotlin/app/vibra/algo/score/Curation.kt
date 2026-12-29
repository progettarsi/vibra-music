/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.score

import app.vibra.algo.AlgoMode
import app.vibra.algo.AlgoTuning
import app.vibra.algo.session.SessionState
import kotlin.math.ceil
import kotlin.math.roundToInt

/** How far a page of proposals is from what the listener is accepting right now. */
data class Drift(val severity: Double, val reseed: Boolean) {
    val drifting get() = severity > 0.0

    companion object {
        val NONE = Drift(0.0, false)
    }
}

/**
 * YouTube is drifting when its proposals stop resembling what was just accepted, when most of them
 * score badly, or when the listener keeps skipping what the radio proposes.
 */
internal fun drift(page: List<Scored>, session: SessionState): Drift {
    if (page.isEmpty()) return Drift.NONE
    var severity = 0.0
    val similarities = page.mapNotNull { it.tagSimilarity }
    if (session.accepted >= 3 && similarities.size >= 3) {
        val mean = similarities.average()
        if (mean < AlgoTuning.DRIFT_SIMILARITY) severity = maxOf(severity, 1.0 - mean / AlgoTuning.DRIFT_SIMILARITY)
    }
    val bad = page.count { it.score < AlgoTuning.DRIFT_BAD_SCORE }.toDouble() / page.size
    if (bad >= 0.5) severity = maxOf(severity, bad)
    if (session.radioSkipStreak >= AlgoTuning.DRIFT_SKIP_STREAK) {
        severity = maxOf(severity, (0.5 + 0.25 * (session.radioSkipStreak - AlgoTuning.DRIFT_SKIP_STREAK)).coerceAtMost(1.0))
    }
    return Drift(severity.coerceIn(0.0, 1.0), session.radioSkipStreak >= AlgoTuning.RESEED_SKIP_STREAK)
}

/**
 * Turns YouTube's page plus the engine's own candidates into what is actually queued.
 *
 * - The worst proposals are dropped, never more than half the page.
 * - The engine's candidates come in when they beat the page, and more of them when YouTube drifts.
 * - Discoveries beyond the listener's share are dropped, but only as far as the profile is trusted
 *   ([confidence]) and never so far that the queue runs short.
 * - At least [freshShare] of the page is fresh (not heard in the last days), see [ensureFresh].
 * - The order avoids the same artist twice in a row, and a discovery never opens the page or
 *   follows another discovery.
 */
internal fun curate(
    page: List<Scored>,
    extras: List<Scored>,
    discoveryShare: Double,
    confidence: Double,
    session: SessionState,
    previousArtists: List<String> = emptyList(),
    freshShare: Double = 0.0,
    mode: AlgoMode = AlgoMode.DYNAMIC,
): List<Scored> {
    if (page.isEmpty() && extras.isEmpty()) return emptyList()
    val preset = mode.profile()
    val state = drift(page, session)
    val size = page.size

    val droppable = (size / 2).coerceAtLeast(0)
    val dropped =
        page.filter { it.score < AlgoTuning.DRIFT_DROP_SCORE || it.id in session.skipped }
            .sortedBy { it.score }
            .take(droppable)
            .mapTo(HashSet()) { it.id }
    val kept = page.filterNot { it.id in dropped }

    val keptIds = kept.mapTo(HashSet()) { it.id }
    val usable = extras.filter { it.id !in keptIds && it.id !in session.skipped }.sortedByDescending { it.score }
    val median = kept.map { it.score }.sorted().let { if (it.isEmpty()) Double.NEGATIVE_INFINITY else it[it.size / 2] }
    val base = maxOf(size, AlgoTuning.MIN_PAGE)
    val effectiveShare =
        if (session.discoveryCooldown > 0) 0.0
        else discoveryShare.coerceIn(0.0, preset.exploreSessionCap)
    // Without drift the engine only adds what clearly beats YouTube's middle; with drift it steps in.
    val wanted =
        if (state.drifting) ceil(state.severity * base / 2.0).toInt().coerceAtLeast(2)
        else (base * preset.extraShare * (0.5 + confidence)).roundToInt()
    val totalInject = wanted + dropped.size.coerceAtMost(wanted)

    // Discoveries lack song/artist/liked affinity bonuses, so on a familiar-heavy page they would
    // be crowded out by the familiar extras and the inflated page median. Reserve a share of
    // injection slots for strong extra discoveries when the listener wants exploration.
    val keptDiscoveries = kept.filter { it.discovery }
    val pageNeedsDiscoveries = keptDiscoveries.size < (effectiveShare * base).roundToInt()
    val discoveryBar =
        if (pageNeedsDiscoveries) {
            val discMed = keptDiscoveries.map { it.score }.sorted().let { if (it.isEmpty()) AlgoTuning.EXTRA_DISCOVERY_MIN_SCORE else it[it.size / 2] }
            minOf(median, maxOf(discMed, AlgoTuning.EXTRA_DISCOVERY_MIN_SCORE))
        } else {
            median
        }
    val extraDiscoveries =
        if (effectiveShare > 0.0 && totalInject > 0) {
            val discSlots =
                if (pageNeedsDiscoveries) ceil(totalInject * effectiveShare).toInt().coerceAtLeast(1)
                else (totalInject * effectiveShare).roundToInt()
            usable.filter { it.discovery && (state.drifting || it.score > discoveryBar) }.take(discSlots)
        } else {
            emptyList()
        }
    val extraDiscoveryIds = extraDiscoveries.mapTo(HashSet()) { it.id }
    val extraRest =
        usable.filter { it.id !in extraDiscoveryIds && (state.drifting || it.score > median) }
            .take((totalInject - extraDiscoveries.size).coerceAtLeast(0))
    val injected = extraDiscoveries + extraRest

    // When bold modes inject more engine tracks, displace the weakest kept YouTube proposals
    // rather than bloating the batch far past its natural size (which would dilute freshShare).
    val maxPoolSize = size + (size / 4).coerceAtLeast(3)
    val excess = (kept.size + injected.size - maxPoolSize).coerceAtLeast(0)
    val trimmedKept =
        if (excess > 0 && injected.isNotEmpty() && kept.size > excess) {
            val displaced = kept.sortedBy { it.score }.take(excess).mapTo(HashSet()) { it.id }
            kept.filterNot { it.id in displaced }
        } else {
            kept
        }

    val pool = trimmedKept + injected
    val discoveries = pool.filter { it.discovery }.sortedByDescending { it.score }
    val allowedByShare = (effectiveShare * pool.size).roundToInt()
    // With a thin profile "never heard" describes nearly everything, so the share is not enforced yet.
    val allowed = allowedByShare + ((1.0 - confidence.coerceIn(0.0, 1.0)) * (discoveries.size - allowedByShare).coerceAtLeast(0)).roundToInt()
    val floor = maxOf(AlgoTuning.MIN_PAGE, size / 3).coerceAtMost(pool.size)
    val safeCount = pool.size - discoveries.size
    val keepDiscoveries = maxOf(allowed, floor - safeCount).coerceIn(0, discoveries.size)
    val discoveryIds = discoveries.take(keepDiscoveries).mapTo(HashSet()) { it.id }
    val selected = pool.filter { !it.discovery || it.id in discoveryIds }
    // Everything set aside along the way can still freshen the page, except what was dropped as bad.
    val reserve = (pool + usable).filter { it.id !in dropped }

    return arrange(ensureFresh(selected, reserve, freshShare, session), previousArtists)
}

/**
 * Makes sure at least [share] of [selected] is fresh, so the same favourites cannot fill a whole
 * batch. Missing fresh songs come from [reserve], known songs first and discoveries after them, and
 * each one takes the place of the weakest song heard lately; the batch keeps its size. When the
 * reserve has nothing fresh, the batch stays as it is.
 */
internal fun ensureFresh(
    selected: List<Scored>,
    reserve: List<Scored>,
    share: Double,
    session: SessionState,
): List<Scored> {
    if (share <= 0.0 || selected.isEmpty()) return selected
    val needed = ceil(share.coerceAtMost(1.0) * selected.size).toInt()
    val missing = needed - selected.count { it.fresh }
    if (missing <= 0) return selected
    val taken = selected.mapTo(HashSet()) { it.id }
    val incoming =
        reserve.asSequence()
            .filter { it.fresh && it.id !in taken && it.id !in session.skipped }
            .filter { !it.discovery || session.discoveryCooldown == 0 }
            .distinctBy { it.id }
            .sortedWith(compareBy<Scored> { it.discovery }.thenByDescending { it.score })
            .take(missing)
            .toList()
    if (incoming.isEmpty()) return selected
    val out = selected.filterNot { it.fresh }.sortedBy { it.score }.take(incoming.size).mapTo(HashSet()) { it.id }
    return selected.filterNot { it.id in out } + incoming.take(out.size)
}

/**
 * Orders candidates by score while keeping the listening varied: no artist twice in a row, no
 * artist over a quarter of the page, and discoveries placed after a safe track.
 */
internal fun arrange(candidates: List<Scored>, previousArtists: List<String> = emptyList()): List<Scored> {
    if (candidates.size <= 1) return candidates
    val safe = candidates.filterNot { it.discovery }.sortedByDescending { it.score }.toMutableList()
    val discoveries = candidates.filter { it.discovery }.sortedByDescending { it.score }.toMutableList()
    val out = ArrayList<Scored>(candidates.size)
    val perArtist = HashMap<String, Int>()
    val cap = ceil(candidates.size * AlgoTuning.ARTIST_SHARE_CAP).toInt().coerceAtLeast(2)
    var lastArtists = previousArtists

    fun take(from: MutableList<Scored>) {
        if (from.isEmpty()) return
        fun clash(item: Scored) = item.candidate.artistIds.any { it in lastArtists }
        fun full(item: Scored) = item.candidate.artistIds.any { (perArtist[it] ?: 0) >= cap }
        val pick = from.firstOrNull { !clash(it) && !full(it) } ?: from.firstOrNull { !clash(it) } ?: from.first()
        from.remove(pick)
        out += pick
        pick.candidate.artistIds.forEach { perArtist[it] = (perArtist[it] ?: 0) + 1 }
        lastArtists = pick.candidate.artistIds
    }

    // Safe tracks are dealt into as many runs as there are gaps around the discoveries, the first
    // runs getting the remainder: the page opens on something safe and discoveries stay apart
    // for as long as there are safe tracks to put between them.
    val runs = discoveries.size + 1
    val base = safe.size / runs
    val extra = safe.size % runs
    for (run in 0 until runs) {
        repeat(base + if (run < extra) 1 else 0) { take(safe) }
        take(discoveries)
    }
    return out
}

/**
 * A new order for items already queued, after something was learned. Nothing is added or dropped:
 * the same items, the ones that fit the moment first.
 */
internal fun rerank(upcoming: List<Scored>, previousArtists: List<String>): List<Scored> =
    arrange(upcoming, previousArtists)

/**
 * Picks [size] songs for the engine's own queue out of everything it could play: mostly what is
 * safe, plus the listener's share of discoveries. With a thin profile there is little that counts
 * as safe, so discoveries fill what is missing.
 */
internal fun mix(
    candidates: List<Scored>,
    size: Int,
    discoveryShare: Double,
    confidence: Double,
    session: SessionState,
    previousArtists: List<String> = emptyList(),
    freshShare: Double = 0.0,
    mode: AlgoMode = AlgoMode.DYNAMIC,
): List<Scored> {
    if (candidates.isEmpty() || size <= 0) return emptyList()
    val preset = mode.profile()
    val usable = candidates.filter { it.id !in session.skipped }.distinctBy { it.id }
    val safe = usable.filterNot { it.discovery }.sortedByDescending { it.score }
    val discoveries = usable.filter { it.discovery }.sortedByDescending { it.score }
    val share = if (session.discoveryCooldown > 0) 0.0 else discoveryShare.coerceIn(0.0, preset.exploreSessionCap)
    val wanted = (share * size).roundToInt()
    // An untrusted profile cannot tell what is safe; let discoveries make up the difference.
    val relaxed = wanted + ((1.0 - confidence.coerceIn(0.0, 1.0)) * (size - wanted)).roundToInt()
    val takeSafe = minOf(safe.size, size - minOf(wanted, discoveries.size))
    val takeNew = minOf(discoveries.size, maxOf(wanted, minOf(relaxed, size - takeSafe)))
    val chosen = arrange(safe.take(takeSafe) + discoveries.take(takeNew), previousArtists).take(size)
    val fresh = ensureFresh(chosen, usable, freshShare, session)
    return if (fresh === chosen) chosen else arrange(fresh, previousArtists)
}
