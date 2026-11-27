/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import java.text.Normalizer
import kotlin.math.abs

/**
 * Deterministic track matcher across external catalogs (Tidal, Monochrome, Apple Music, Qobuz, etc.).
 * Separates stereo and Dolby Atmos rows cleanly when catalogs list Atmos as a distinct track.
 */
object TrackMatcher {

    data class Candidate(
        val id: String,
        val title: String,
        val artist: String,
        val album: String? = null,
        val durationMs: Long? = null,
        val isrc: String? = null,
        val isDolbyAtmos: Boolean = false,
        val isHiRes: Boolean = false,
    )

    data class ScoredCandidate(
        val candidate: Candidate,
        val score: Float,
    )

    private val parenNoise = Regex(
        "\\((?:feat\\.?|ft\\.?|with|remaster(?:ed)?|deluxe|explicit|official\\s+(?:audio|video|lyric)|bonus\\s+track)[^)]*\\)",
        RegexOption.IGNORE_CASE,
    )
    private val bracketNoise = Regex(
        "\\[(?:feat\\.?|ft\\.?|remaster(?:ed)?|explicit|official\\s+(?:audio|video)|hd|hq)[^]]*]",
        RegexOption.IGNORE_CASE,
    )
    private val featSuffix = Regex("\\s+(?:feat\\.?|ft\\.?)\\s+.*$", RegexOption.IGNORE_CASE)
    private val nonAlphaNum = Regex("[^a-z0-9\\s]")
    private val multiSpace = Regex("\\s+")
    private val versionMarkers = listOf(
        "live",
        "acoustic",
        "instrumental",
        "karaoke",
        "sped up",
        "slowed",
        "remix",
        "cover",
        "tribute",
    )

    fun coreTitle(raw: String): String =
        raw
            .replace(parenNoise, " ")
            .replace(bracketNoise, " ")
            .replace(featSuffix, "")
            .let(::normalizeText)

    fun normalizeText(raw: String): String {
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val withoutMarks = decomposed.replace(Regex("\\p{M}+"), "")
        return withoutMarks
            .lowercase()
            .replace("&", " and ")
            .replace(nonAlphaNum, " ")
            .replace(multiSpace, " ")
            .trim()
    }

    fun score(query: ExternalTrackQuery, candidate: Candidate): Float {
        if (!query.isrc.isNullOrBlank() &&
            !candidate.isrc.isNullOrBlank() &&
            query.isrc.equals(candidate.isrc, ignoreCase = true)
        ) {
            return 1.0f
        }

        val qTitle = coreTitle(query.title)
        val cTitle = coreTitle(candidate.title)
        if (qTitle.isEmpty() || cTitle.isEmpty()) return 0f

        val titleScore = tokenSimilarity(qTitle, cTitle)
        if (titleScore < 0.45f) return 0f

        val qArtists = query.artists.map(::normalizeText).filter { it.isNotEmpty() }
        val cArtist = normalizeText(candidate.artist)
        val artistScore = if (qArtists.isEmpty() || cArtist.isEmpty()) {
            0.5f
        } else {
            qArtists.maxOf { qa ->
                when {
                    cArtist == qa || cArtist.contains(qa) || qa.contains(cArtist) -> 1.0f
                    else -> tokenSimilarity(qa, cArtist)
                }
            }
        }
        if (artistScore < 0.30f) return 0f

        val durationScore = durationSimilarity(query.durationMs, candidate.durationMs)
        if (durationScore == 0f) return 0f

        val versionPenalty = versionMismatchPenalty(query.title, candidate.title)
        val albumBonus = if (!query.album.isNullOrBlank() && !candidate.album.isNullOrBlank()) {
            val qa = normalizeText(query.album)
            val ca = normalizeText(candidate.album)
            if (qa == ca) 0.05f else 0f
        } else {
            0f
        }

        return (titleScore * 0.50f + artistScore * 0.35f + durationScore * 0.15f + albumBonus - versionPenalty)
            .coerceIn(0f, 1f)
    }

    fun ranked(
        query: ExternalTrackQuery,
        candidates: List<Candidate>,
        preferAtmos: Boolean = false,
        minScore: Float = 0.58f,
    ): List<ScoredCandidate> {
        val scored = candidates
            .map { ScoredCandidate(it, score(query, it)) }
            .filter { it.score >= minScore }
            .sortedByDescending { it.score }

        val (immersive, stereo) = scored.partition { it.candidate.isDolbyAtmos }
        return if (preferAtmos) immersive + stereo else stereo + immersive
    }

    private fun durationSimilarity(expectedMs: Long?, actualMs: Long?): Float {
        if (expectedMs == null || expectedMs <= 0L || actualMs == null || actualMs <= 0L) return 0.7f
        val deltaSec = abs(expectedMs - actualMs) / 1000.0
        return when {
            deltaSec <= 3.0 -> 1.0f
            deltaSec <= 8.0 -> 0.85f
            deltaSec <= 15.0 -> 0.55f
            deltaSec <= 30.0 -> 0.25f
            else -> 0.0f
        }
    }

    private fun versionMismatchPenalty(queryTitle: String, candidateTitle: String): Float {
        val qNorm = normalizeText(queryTitle)
        val cNorm = normalizeText(candidateTitle)
        for (marker in versionMarkers) {
            val inQ = marker in qNorm
            val inC = marker in cNorm
            if (inQ != inC) return 0.30f
        }
        return 0f
    }

    private fun tokenSimilarity(a: String, b: String): Float {
        if (a == b) return 1.0f
        val ta = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val tb = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        val intersection = ta.intersect(tb).size.toFloat()
        val union = ta.union(tb).size.toFloat()
        return intersection / union
    }
}
