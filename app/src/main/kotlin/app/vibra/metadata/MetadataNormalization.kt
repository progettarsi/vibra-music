/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata

import java.text.Normalizer
import java.util.Locale

/**
 * Deterministic normalization and safe deduplication helpers shared by
 * [MetadataEnrichmentRegistry] and the Hybrid Album Resolver.
 *
 * Guardrail for short titles: NEVER use substring matching (which causes false positives
 * on short titles like "IO", "1", "S" or homonymous singles). Deduplication uses ONLY:
 * 1. Exact equality on normalized titles, OR
 * 2. Token Jaccard similarity >= 0.85 strictly when BOTH titles have at least 3 tokens.
 */
object MetadataNormalization {
    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val EDITION_BRACKETS =
        Regex(
            """[\(\[]\s*(?:deluxe(?:\s+edition|\s+version)?|explicit(?:\s+version)?|clean(?:\s+version)?|remaster(?:ed)?(?:\s+\d{4})?|bonus\s+track(?:s)?(?:\s+version|\s+edition)?|expanded(?:\s+edition)?|special\s+edition|anniversary\s+edition|complete\s+edition|collector'?s\s+edition|standard\s+edition|super\s+deluxe|reissue|feat\.?[^)\]]*|ft\.?[^)\]]*|featuring[^)\]]*|with\s+[^)\]]*)\s*[\)\]]""",
            RegexOption.IGNORE_CASE,
        )
    private val TRAILING_SUFFIX =
        Regex(
            """(?:\s*[-–—]\s*(?:single|ep|deluxe(?:\s+edition|\s+version)?|explicit|remaster(?:ed)?(?:\s+\d{4})?|bonus\s+track(?:s)?(?:\s+version)?|expanded\s+edition|complete\s+edition))$""",
            RegexOption.IGNORE_CASE,
        )
    private val NON_ALNUM = Regex("[^\\p{L}\\p{Nd}]+")
    private val MULTI_SPACE = Regex("\\s+")

    const val MIN_JACCARD_TOKENS = 3
    const val MIN_JACCARD_SCORE = 0.85

    /** Normalizes an album/track/artist title for exact comparison & alias indexing. */
    fun normalizeTitle(raw: String): String {
        if (raw.isBlank()) return ""
        var s = Normalizer.normalize(raw, Normalizer.Form.NFKD)
        s = DIACRITICS.replace(s, "")
        s = s.replace('$', 's').replace('&', ' ')
        // Iteratively strip trailing/bracketed edition markers (e.g. "(Deluxe) [Explicit] - EP")
        var prev: String
        do {
            prev = s
            s = EDITION_BRACKETS.replace(s, " ")
            s = TRAILING_SUFFIX.replace(s.trim(), "")
        } while (s != prev)
        s = NON_ALNUM.replace(s.lowercase(Locale.ROOT), " ")
        return MULTI_SPACE.replace(s, " ").trim()
    }

    /** Normalizes an artist name (strips diacritics, punctuation, "$ -> s", lowercase). */
    fun normalizeArtist(raw: String): String {
        if (raw.isBlank()) return ""
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFKD)
        val stripped = DIACRITICS.replace(decomposed, "").replace('$', 's')
        val clean = NON_ALNUM.replace(stripped.lowercase(Locale.ROOT), " ")
        return MULTI_SPACE.replace(clean, " ").trim()
    }

    fun tokens(normalized: String): List<String> =
        normalized.split(' ').filter { it.isNotEmpty() }

    /**
     * Safe album/release title equivalence check.
     * - Exact match on normalized title -> true.
     * - Otherwise, ONLY if both normalized titles have >= 3 distinct tokens, checks Jaccard >= 0.85.
     * - Never performs substring containment matching.
     */
    fun titlesMatchSafely(aRaw: String, bRaw: String): Boolean {
        val a = normalizeTitle(aRaw)
        val b = normalizeTitle(bRaw)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true

        val tokensA = tokens(a).toSet()
        val tokensB = tokens(b).toSet()
        if (tokensA.size < MIN_JACCARD_TOKENS || tokensB.size < MIN_JACCARD_TOKENS) {
            return false
        }
        val intersection = tokensA.count { it in tokensB }
        val union = tokensA.size + tokensB.size - intersection
        if (union <= 0) return false
        return intersection.toDouble() / union.toDouble() >= MIN_JACCARD_SCORE
    }

    /** Safe artist equality (exact normalized match, or exact match after stripping spaces e.g. "tha supreme" vs "thasupreme"). */
    fun artistsMatchSafely(aRaw: String, bRaw: String): Boolean {
        val a = normalizeArtist(aRaw)
        val b = normalizeArtist(bRaw)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val compactA = a.replace(" ", "")
        val compactB = b.replace(" ", "")
        return compactA.length >= 4 && compactA == compactB
    }

    fun artistEntityKey(browseId: String): String = "artist:$browseId"
    fun albumEntityKey(albumId: String): String = "album:$albumId"
    fun playlistEntityKey(playlistId: String): String = "playlist:$playlistId"
    fun songEntityKey(songId: String): String = "song:$songId"

    fun artistLookupAlias(name: String): String? =
        normalizeArtist(name).takeIf { it.isNotEmpty() }?.let { "artist_name:$it" }

    fun albumLookupAlias(artistName: String, albumTitle: String): String? {
        val normArtist = normalizeArtist(artistName)
        val normTitle = normalizeTitle(albumTitle)
        if (normArtist.isEmpty() || normTitle.isEmpty()) return null
        return "album_name:$normArtist|$normTitle"
    }
}
