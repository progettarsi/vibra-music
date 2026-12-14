/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import app.vibra.ui.components.MediaCardKind
import java.util.Locale
import kotlin.math.abs

/**
 * Lightweight, thread-safe impression memory for the 3-tile "For You" Quick Access Bento
 * (Slot 0 directly under the For You hero) and top Home shelves.
 *
 * Applies strong temporary decay to items recently surfaced in Slot 0 so consecutive manual
 * refreshes or different sessions across the day genuinely rotate the 3 tiles instead of pinning
 * the exact same song + album + playlist forever.
 */
class ForYouExposureTracker(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    private val lastShownAtMs = HashMap<String, Long>()
    private val showCount = HashMap<String, Int>()
    private var lastBatchKeys: Set<String> = emptySet()
    private var lastKindSignature: List<MediaCardKind>? = null

    @Synchronized
    fun snapshot(nowMs: Long): ForYouExposureSnapshot {
        pruneExpired(nowMs)
        return ForYouExposureSnapshot(
            lastShownAtMs = HashMap(lastShownAtMs),
            showCount = HashMap(showCount),
            lastBatchKeys = HashSet(lastBatchKeys),
            lastKindSignature = lastKindSignature,
            cooldownMs = cooldownMs,
        )
    }

    @Synchronized
    fun recordSelection(
        cards: List<HomeCardModel>,
        nowMs: Long,
    ) {
        if (cards.isEmpty()) return
        pruneExpired(nowMs)
        val batch = HashSet<String>(cards.size)
        for (card in cards) {
            val key = card.canonicalKey ?: card.id
            batch += key
            lastShownAtMs[key] = nowMs
            showCount[key] = (showCount[key] ?: 0) + 1
        }
        lastBatchKeys = batch
        lastKindSignature = cards.map { it.kind }
    }

    @Synchronized
    fun clear() {
        lastShownAtMs.clear()
        showCount.clear()
        lastBatchKeys = emptySet()
        lastKindSignature = null
    }

    private fun pruneExpired(nowMs: Long) {
        val iter = lastShownAtMs.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            val age = nowMs - entry.value
            if (age < 0L || age >= cooldownMs) {
                iter.remove()
                showCount.remove(entry.key)
            }
        }
    }

    companion object {
        /** 4-hour decay window for Slot 0 Quick Access impression rotation. */
        const val DEFAULT_COOLDOWN_MS: Long = 4L * 60L * 60L * 1_000L
    }
}

data class ForYouExposureSnapshot(
    val lastShownAtMs: Map<String, Long> = emptyMap(),
    val showCount: Map<String, Int> = emptyMap(),
    val lastBatchKeys: Set<String> = emptySet(),
    val lastKindSignature: List<MediaCardKind>? = null,
    val cooldownMs: Long = ForYouExposureTracker.DEFAULT_COOLDOWN_MS,
) {
    companion object {
        val EMPTY = ForYouExposureSnapshot()
    }
}

/** Candidate entering the dynamic 3-tile For You Bento composer. */
data class ForYouCandidate(
    val card: HomeCardModel,
    val baseAffinity: Double,
    val artistKey: String?,
)

/**
 * Dynamic, score-driven anti-repetition composer for the 3 tiles directly under "For You".
 *
 * Replaces the rigid `(Song, Album, Playlist)` slot layout with a heterogeneous pool scorer that:
 * - Produces varied 3-tile compositions across sessions and refreshes (e.g. `2 Song + 1 Album`,
 *   `1 Song + 2 Album`, `2 Playlist + 1 Album`, `3 Album`, `2 Song + 1 Playlist`,
 *   `1 Song + 1 Album + 1 Playlist`, etc.).
 * - Enforces zero entity duplicates and strict primary-artist diversity whenever alternatives exist.
 * - Applies strong impression decay to recently shown tiles + immediate-repeat penalty +
 *   deterministic session/refresh jitter so consecutive refreshes genuinely rotate content.
 * - Filters low-affinity / negative-taste candidates and podcasts/artists.
 */
object ForYouQuickAccessComposer {
    private const val TARGET_COUNT = 3
    private const val MIN_AFFINITY_FLOOR = 0.05
    private const val UNSEEN_FRESHNESS_BONUS = 0.24
    private const val MAX_COOLDOWN_PENALTY = 0.85
    private const val IMMEDIATE_REPEAT_PENALTY = 0.55
    private const val REPEAT_COUNT_STEP_PENALTY = 0.14
    private const val JITTER_AMPLITUDE = 0.16
    private const val SAME_SIGNATURE_PENALTY = 0.18
    private const val THIRD_SAME_KIND_SOFT_PENALTY = 0.08
    private const val SECOND_SAME_KIND_SOFT_PENALTY = 0.02

    fun compose(
        candidates: List<ForYouCandidate>,
        exposure: ForYouExposureSnapshot = ForYouExposureSnapshot.EMPTY,
        nowMs: Long = System.currentTimeMillis(),
        sessionSeed: Long = 0L,
        seenCanonicalKeys: Set<String> = emptySet(),
    ): List<HomeCardModel> {
        // 1. Deduplicate and filter valid music candidates (Songs, Albums, Playlists only)
        val deduped = LinkedHashMap<String, ForYouCandidate>()
        for (cand in candidates) {
            val card = cand.card
            if (card.kind == MediaCardKind.Artist || card.kind == MediaCardKind.Podcast || card.isPodcast) continue
            if (cand.baseAffinity < MIN_AFFINITY_FLOOR && card.tasteScore < 0.0) continue
            val key = card.canonicalKey ?: card.id
            if (key in seenCanonicalKeys) continue
            val existing = deduped[key]
            if (existing == null || cand.baseAffinity > existing.baseAffinity) {
                deduped[key] = cand
            }
        }
        if (deduped.size < TARGET_COUNT) return emptyList()

        // 2. Score each candidate with affinity + freshness - impression decay + controlled seed jitter
        val scored =
            deduped.entries.map { (key, cand) ->
                val lastShown = exposure.lastShownAtMs[key]
                val cooldownPenalty =
                    if (lastShown != null && exposure.cooldownMs > 0L) {
                        val age = (nowMs - lastShown).coerceAtLeast(0L)
                        if (age < exposure.cooldownMs) {
                            val recencyFactor = 1.0 - (age.toDouble() / exposure.cooldownMs.toDouble())
                            MAX_COOLDOWN_PENALTY * recencyFactor
                        } else {
                            0.0
                        }
                    } else {
                        0.0
                    }
                val immediatePenalty = if (key in exposure.lastBatchKeys) IMMEDIATE_REPEAT_PENALTY else 0.0
                val countPenalty = ((exposure.showCount[key] ?: 0).coerceAtMost(4)) * REPEAT_COUNT_STEP_PENALTY
                val freshnessBonus = if (lastShown == null) UNSEEN_FRESHNESS_BONUS else 0.0
                val jitter = deterministicJitter(sessionSeed, key) * JITTER_AMPLITUDE
                val effective =
                    cand.baseAffinity +
                        cand.card.tasteScore.coerceIn(-0.4, 0.5) +
                        freshnessBonus -
                        cooldownPenalty -
                        immediatePenalty -
                        countPenalty +
                        jitter
                ScoredCandidate(
                    key = key,
                    candidate = cand,
                    effectiveScore = effective,
                )
            }

        // 3. Greedy 3-tile selection with artist diversity & dynamic composition variety
        val remaining = scored.sortedByDescending { it.effectiveScore }.toMutableList()
        val picked = ArrayList<ScoredCandidate>(TARGET_COUNT)
        val usedArtists = HashSet<String>()
        val kindCounts = HashMap<MediaCardKind, Int>()

        while (picked.size < TARGET_COUNT && remaining.isNotEmpty()) {
            // Prefer candidates from artists not yet selected in this 3-tile row
            val artistDiversePool =
                remaining.filter { sc ->
                    val artist = sc.candidate.artistKey
                    artist.isNullOrBlank() || artist !in usedArtists
                }
            val pool = artistDiversePool.ifEmpty { remaining }

            val best =
                pool.maxByOrNull { sc ->
                    val kind = sc.candidate.card.kind
                    val countOfKind = kindCounts[kind] ?: 0
                    val kindPenalty =
                        when (countOfKind) {
                            0 -> 0.0
                            1 -> SECOND_SAME_KIND_SOFT_PENALTY
                            else -> THIRD_SAME_KIND_SOFT_PENALTY
                        }
                    // When picking the 3rd tile, gently discourage repeating the exact same 3-kind
                    // signature as the immediately preceding refresh if alternatives are competitive.
                    val signaturePenalty =
                        if (picked.size == TARGET_COUNT - 1 && exposure.lastKindSignature != null) {
                            val candidateSig = (picked.map { it.candidate.card.kind } + kind)
                            if (candidateSig == exposure.lastKindSignature) SAME_SIGNATURE_PENALTY else 0.0
                        } else {
                            0.0
                        }
                    sc.effectiveScore - kindPenalty - signaturePenalty
                } ?: break

            picked += best
            remaining.remove(best)
            best.candidate.artistKey?.takeIf { it.isNotBlank() }?.let { usedArtists += it }
            kindCounts[best.candidate.card.kind] = (kindCounts[best.candidate.card.kind] ?: 0) + 1
        }

        return if (picked.size == TARGET_COUNT) picked.map { it.candidate.card } else emptyList()
    }

    /** Extracts a normalized primary artist key for artist-diversity checks. */
    fun extractArtistKey(
        subtitle: String?,
        explicitArtist: String? = null,
    ): String? {
        val raw =
            explicitArtist?.takeIf { it.isNotBlank() }
                ?: subtitle
                    ?.substringBefore("·")
                    ?.substringBefore(",")
                    ?.substringBefore("&")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                ?: return null
        val norm = HomeLayoutComposer.normalizeKeyToken(raw)
        if (norm.isEmpty()) return null
        // Ignore generic non-artist subtitles such as track counts ("24 songs") or generic labels.
        if (norm.matches(NUMERIC_LABEL_REGEX) || norm in GENERIC_SUBTITLES) return null
        return norm
    }

    private fun deterministicJitter(
        seed: Long,
        key: String,
    ): Double {
        var h = seed * 0x9E3779B97F4A7C15UL.toLong()
        for (ch in key) {
            h = (h * 31L) xor ch.code.toLong()
        }
        // SplitMix64 finalizer for uniform distribution in [-1.0, +1.0]
        h = (h xor (h ushr 30)) * -0x40A7B892E31B1A47L
        h = (h xor (h ushr 27)) * -0x6B2FB644EC1CE159L
        h = h xor (h ushr 31)
        val unit = (abs(h % 10_000L)).toDouble() / 10_000.0
        return unit * 2.0 - 1.0
    }

    private data class ScoredCandidate(
        val key: String,
        val candidate: ForYouCandidate,
        val effectiveScore: Double,
    )

    private val NUMERIC_LABEL_REGEX = Regex("^\\d+\\s+(?:songs?|brani|tracks?|elementi|items?)$")
    private val GENERIC_SUBTITLES = setOf("playlist", "album", "song", "single", "ep", "mix", "spotify", "youtube music")
}
