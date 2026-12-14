/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.spotify

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Rigorous anti-cover / anti-wrong-version track matcher used for both:
 * - Inbound Spotify -> YouTube Music resolution
 * - Outbound VIBRA -> Spotify reverse resolution
 *
 * Enforces mandatory hard gates before assigning a confidence score:
 * 1. **Variant / Anti-Cover Gate**: rejects covers, karaoke, tribute, sped-up, slowed, reverb,
 *    nightcore, 8D, instrumental, acoustic, live, remix, piano/guitar versions, lullaby, lo-fi,
 *    ringtone, "originally performed by", "made famous by", etc. whenever those markers are NOT
 *    present in the expected track's title or album.
 * 2. **Tribute / Cover Channel Gate**: rejects generic karaoke/cover/tribute channels when the
 *    expected artist is not a tribute/karaoke act.
 * 3. **Mandatory Artist Identity Gate**: requires genuine overlap with at least one expected artist
 *    (supporting collaborations, `feat.`, `- Topic` / `VEVO` / `Official` suffixes, and `"Artist - Title"`
 *    prefixes on videos).
 * 4. **Title Fidelity Gate**: strips only harmless noise tags (`Official Audio`, `Remastered`, `feat.`,
 *    etc.), preserves meaningful tokens, and guards short 1-2 word titles against substring false positives.
 * 5. **Duration Tolerance Gate**: rewards <= 3-5s match, penalizes > 10s, and hard-rejects extreme
 *    mismatches (> 45s on songs / > 25s on video fallback).
 */
object SpotifyTrackScorer {
    const val SONG_MIN_THRESHOLD = 0.72
    const val SONG_FAST_ACCEPT_THRESHOLD = 0.86
    const val VIDEO_MIN_THRESHOLD = 0.80
    const val OUTBOUND_MIN_THRESHOLD = 0.72

    enum class RejectReason {
        EMPTY_METADATA,
        VARIANT_MISMATCH,
        TRIBUTE_CHANNEL,
        ARTIST_MISMATCH,
        TITLE_MISMATCH,
        DURATION_MISMATCH,
        BELOW_THRESHOLD,
    }

    data class TrackSpec(
        val title: String,
        val artists: List<String>,
        val album: String? = null,
        val durationMs: Int = 0,
        val isrc: String? = null,
    )

    data class CandidateSpec(
        val title: String,
        val artists: List<String>,
        val album: String? = null,
        val durationSec: Int? = null,
        val isVideo: Boolean = false,
        val fromIsrcQuery: Boolean = false,
    )

    data class Evaluation(
        val accepted: Boolean,
        val score: Double,
        val rejectReason: RejectReason? = null,
        val titleScore: Double = 0.0,
        val artistScore: Double = 0.0,
        val durationScore: Double = 0.0,
    )

    private val NON_ALNUM_UNICODE = Regex("[^\\p{L}\\p{Nd}\\s]+")
    private val MULTI_SPACE = Regex("\\s+")

    private val MULTI_ARTIST_SPLIT =
        Regex(
            """\s*(?:,|&|;|/|\bfeat\.?|\bft\.?|\bfeaturing\b|\bwith\b|\bcon\b)\s*""",
            RegexOption.IGNORE_CASE,
        )
    private val COLLAB_X_SPLIT = Regex("""(?<=\S{2})\s+[x×]\s+(?=\S{2})""", RegexOption.IGNORE_CASE)

    private val CHANNEL_TOPIC_SUFFIX = Regex("""\s*[-–—]\s*topic$""", RegexOption.IGNORE_CASE)
    private val CHANNEL_VEVO_SUFFIX = Regex("""(?:\s+|(?<=\S))vevo$""", RegexOption.IGNORE_CASE)
    private val CHANNEL_OFFICIAL_SUFFIX =
        Regex("""\s+official(?:\s+(?:channel|music|artist|vevo))?$""", RegexOption.IGNORE_CASE)
    private val CHANNEL_HARMLESS_TOKENS =
        setOf("music", "official", "topic", "vevo", "channel", "records", "tv", "sound", "sounds")

    private val TITLE_ARTIST_PREFIX_SEPARATOR = Regex("""\s+(?:[-–—|])\s+|:\s+""")

    // Harmless parenthetical / bracket tags stripped ONLY AFTER variant checks.
    private val HARMLESS_PAREN_TAG =
        Regex(
            """\s*[\(\[]\s*(?:official(?:\s+music|\s+lyric)?\s*(?:video|audio|visualizer)|lyric\s+video|lyrics?|testo|visual(?:izer)?|audio(?:\s+ufficiale)?|video\s+ufficiale|prod\.?[^)\]]*|feat\.?[^)\]]*|ft\.?[^)\]]*|featuring[^)\]]*|with\s+[^)\]]*|con\s+[^)\]]*|explicit(?:\s+version)?|clean(?:\s+version)?|(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?(?:\s+version)?|album\s+version|single\s+version|radio\s+edit|original\s+mix|hd|hq|4k|bonus\s+track)\s*[\)\]]""",
            RegexOption.IGNORE_CASE,
        )
    private val TRAILING_FEAT_OR_PROD =
        Regex(
            """\s+(?:feat\.?|ft\.?|featuring|prod\.?)\s+.*$""",
            RegexOption.IGNORE_CASE,
        )
    private val TRAILING_HYPHEN_NOISE =
        Regex(
            """\s*[-–—]\s*(?:official(?:\s+music|\s+lyric)?\s*(?:video|audio|visualizer)|audio(?:\s+ufficiale)?|video\s+ufficiale|lyric\s+video|visual(?:izer)?|prod\.?.*|(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?(?:\s+version)?|single\s+version|album\s+version|radio\s+edit)$""",
            RegexOption.IGNORE_CASE,
        )
    private val INLINE_FEAT_EXTRACT =
        Regex(
            """(?:[\(\[]\s*(?:feat\.?|ft\.?|featuring|with|con)\s+([^)\]]+)[\)\]]|\b(?:feat\.?|ft\.?|featuring)\s+([^(\[\-–—]+))""",
            RegexOption.IGNORE_CASE,
        )

    private data class VariantRule(
        val id: String,
        val regex: Regex,
    )

    // Checked symmetrically on raw diacritic-folded text (title + artist/channel + album).
    // If the candidate matches a rule that the expected Spotify track does NOT match -> HARD REJECT.
    private val VARIANT_RULES: List<VariantRule> =
        listOf(
            "cover" to """\bcovers?\b""",
            "karaoke" to """\bkaraoke\b""",
            "tribute" to """\btribute\b""",
            "instrumental" to """\binstrumental\b""",
            "acoustic" to """\bacoustic\b|\bacustica\b|\bacustico\b|\bunplugged\b""",
            "live" to """\blive\b|\bconcert\b|\bdal\s+vivo\b""",
            "sped_up" to """\bsped\s*up\b|\bspeed\s*up\b|\bnightcore\b|\bchipmunk\b""",
            "slowed" to """\bslowed\b|\bchopped\s+and\s+screwed\b""",
            "reverb" to """\breverb\b""",
            "8d" to """\b8d\b|\b8\s*d\s+audio\b""",
            "remix" to """\bremix(?:ed)?\b|\bbootleg\b|\bmashup\b|\bflip\b""",
            "piano_version" to """\bpiano\s+(?:version|cover|rendition|solo|tribute|arrangement)\b""",
            "guitar_version" to """\bguitar\s+(?:version|cover|rendition|solo)\b""",
            "violin_version" to """\bviolin\s+(?:version|cover)\b|\bcello\s+(?:version|cover)\b""",
            "lullaby" to """\blullab(?:y|ies)\b|\bmusic\s+box\b""",
            "lofi" to """\blo[\s-]?fi\b""",
            "ringtone" to """\bringtone\b""",
            "originally_performed_by" to """\boriginally\s+performed\s+by\b|\bmade\s+famous\s+by\b|\bin\s+the\s+style\s+of\b|\btribute\s+to\b""",
            "parody" to """\bparody\b""",
            "backing_track" to """\bbacking\s+track\b|\btype\s+beat\b|\bbase\s+musicale\b|\bminus\s+one\b""",
            "8bit" to """\b8[\s-]?bit\b|\bchiptune\b""",
            "bass_boosted" to """\bbass\s+boosted\b""",
            "tutorial" to """\btutorial\b|\breaction\b|\bmedley\b|\bfull\s+album\b|\bpodcast\b|\binterview\b|\bteaser\b|\btrailer\b|\bsnippet\b""",
            "orchestral" to """\borchestral\s+(?:version|cover)\b""",
            "vocal_cover" to """\bvocal\s+cover\b|\bmetal\s+cover\b|\brock\s+cover\b|\bjazz\s+cover\b""",
        ).map { (id, pattern) -> VariantRule(id, Regex(pattern, RegexOption.IGNORE_CASE)) }

    private val TRIBUTE_CHANNEL_REGEX =
        Regex(
            """\b(?:karaoke|tribute|cover\s+band|covers|lullaby|lullabies|ringtone|music\s+box|sing\s+king|karafun|ameritz|prosource|hit\s+crew|kidz\s+bop|piano\s+tribute|vitamin\s+string|midnite\s+string|rockabye\s+baby|8[\s-]?bit\s+universe|backing\s+tracks?|instrumental\s+hits)\b""",
            RegexOption.IGNORE_CASE,
        )

    fun evaluate(
        expected: TrackSpec,
        candidate: CandidateSpec,
        minThreshold: Double = if (candidate.isVideo) VIDEO_MIN_THRESHOLD else SONG_MIN_THRESHOLD,
    ): Evaluation {
        if (expected.title.isBlank() || candidate.title.isBlank()) {
            return Evaluation(accepted = false, score = 0.0, rejectReason = RejectReason.EMPTY_METADATA)
        }

        val expectedArtistList = extractExpectedArtists(expected)
        val expectedRawForVariant =
            listOfNotNull(
                expected.title,
                expected.album,
                expectedArtistList.joinToString(" "),
            ).joinToString(" ")
        val candidateRawForVariant =
            listOfNotNull(
                candidate.title,
                candidate.album,
                candidate.artists.joinToString(" "),
            ).joinToString(" ")

        // ── Gate 1: Strict Anti-Cover / Variant Symmetry ─────────────────────────
        if (hasDisallowedVariant(expectedRawForVariant, candidateRawForVariant)) {
            return Evaluation(accepted = false, score = 0.0, rejectReason = RejectReason.VARIANT_MISMATCH)
        }

        // ── Gate 2: Generic Tribute / Karaoke / Cover Channel Guard ──────────────
        val expectedArtistCheck = foldForVariantCheck(expectedArtistList.joinToString(" "))
        val candidateArtistCheck = foldForVariantCheck(candidate.artists.joinToString(" "))
        if (TRIBUTE_CHANNEL_REGEX.containsMatchIn(candidateArtistCheck) &&
            !TRIBUTE_CHANNEL_REGEX.containsMatchIn(expectedArtistCheck)
        ) {
            return Evaluation(accepted = false, score = 0.0, rejectReason = RejectReason.TRIBUTE_CHANNEL)
        }

        // ── Gate 3: Mandatory Artist Overlap ─────────────────────────────────────
        val artistGate = evaluateArtistOverlap(expectedArtistList, candidate.artists, candidate.title)
            ?: return Evaluation(accepted = false, score = 0.0, rejectReason = RejectReason.ARTIST_MISMATCH)

        // ── Gate 4: Title Fidelity ───────────────────────────────────────────────
        val titleScore =
            evaluateTitleSimilarity(
                expectedRaw = expected.title,
                candidateRaw = candidate.title,
                expectedArtists = expectedArtistList,
                candidateArtists = candidate.artists,
                expectedAlbum = expected.album,
            ) ?: return Evaluation(accepted = false, score = 0.0, rejectReason = RejectReason.TITLE_MISMATCH)

        // ── Gate 5: Duration Tolerance ───────────────────────────────────────────
        val expectedSec = if (expected.durationMs > 0) expected.durationMs / 1000 else null
        val candSec = candidate.durationSec?.takeIf { it > 0 }
        val diffSec = if (expectedSec != null && candSec != null) abs(expectedSec - candSec) else null

        val albumMatched =
            !expected.album.isNullOrBlank() &&
                !candidate.album.isNullOrBlank() &&
                albumsMatch(expected.album, candidate.album)

        if (diffSec != null && expectedSec != null) {
            val maxAllowedDiff =
                when {
                    candidate.isVideo -> maxOf(25, (expectedSec * 12) / 100)
                    albumMatched -> maxOf(45, (expectedSec * 18) / 100)
                    else -> maxOf(35, (expectedSec * 15) / 100)
                }
            if (diffSec > maxAllowedDiff) {
                return Evaluation(
                    accepted = false,
                    score = 0.0,
                    rejectReason = RejectReason.DURATION_MISMATCH,
                    titleScore = titleScore,
                    artistScore = artistGate.score,
                )
            }
        }

        val durationScore =
            when {
                diffSec != null ->
                    when {
                        diffSec <= 3 -> 1.00
                        diffSec <= 5 -> 0.92
                        diffSec <= 10 -> 0.72
                        diffSec <= 20 -> 0.42
                        diffSec <= 35 -> 0.15
                        else -> 0.0
                    }
                expectedSec == null -> 0.75
                else -> if (candidate.isVideo) 0.35 else 0.55
            }

        // Intentional variant preservation bonus: if Spotify asks for Live/Acoustic/Remix and candidate has it too.
        val matchedIntentionalVariant = hasMatchingIntentionalVariant(expectedRawForVariant, candidateRawForVariant)
        val missingIntentionalVariant =
            !matchedIntentionalVariant && hasExpectedIntentionalVariantMissingInCandidate(expected.title, candidateRawForVariant)

        var score = titleScore * 0.48 + artistGate.score * 0.32 + durationScore * 0.20
        if (albumMatched) score += 0.05
        if (artistGate.isOfficialChannel) score += 0.03
        if (candidate.fromIsrcQuery) score += 0.04
        if (matchedIntentionalVariant) score += 0.05
        if (missingIntentionalVariant) score -= 0.18
        if (candidate.isVideo && !artistGate.isOfficialChannel && diffSec != null && diffSec > 10) {
            score -= 0.08
        }

        score = score.coerceIn(0.0, 1.0)
        val accepted = score >= minThreshold
        return Evaluation(
            accepted = accepted,
            score = score,
            rejectReason = if (accepted) null else RejectReason.BELOW_THRESHOLD,
            titleScore = titleScore,
            artistScore = artistGate.score,
            durationScore = durationScore,
        )
    }

    /** Clean search title keeping intentional variants (Live/Acoustic/Remix) while stripping noise tags. */
    fun cleanTitleForSearch(rawTitle: String): String {
        val core = stripHarmlessNoise(rawTitle)
        return MULTI_SPACE.replace(core, " ").trim().ifBlank { rawTitle.trim() }
    }

    internal fun hasDisallowedVariant(
        expectedRaw: String,
        candidateRaw: String,
    ): Boolean {
        val expFolded = foldForVariantCheck(expectedRaw)
        val candFolded = foldForVariantCheck(candidateRaw)
        return VARIANT_RULES.any { rule ->
            rule.regex.containsMatchIn(candFolded) && !rule.regex.containsMatchIn(expFolded)
        }
    }

    private fun hasMatchingIntentionalVariant(
        expectedRaw: String,
        candidateRaw: String,
    ): Boolean {
        val expFolded = foldForVariantCheck(expectedRaw)
        val candFolded = foldForVariantCheck(candidateRaw)
        return VARIANT_RULES.any { rule ->
            rule.regex.containsMatchIn(expFolded) && rule.regex.containsMatchIn(candFolded)
        }
    }

    private fun hasExpectedIntentionalVariantMissingInCandidate(
        expectedTitleRaw: String,
        candidateRaw: String,
    ): Boolean {
        val expFolded = foldForVariantCheck(expectedTitleRaw)
        val candFolded = foldForVariantCheck(candidateRaw)
        return VARIANT_RULES.any { rule ->
            rule.regex.containsMatchIn(expFolded) && !rule.regex.containsMatchIn(candFolded)
        }
    }

    private data class ArtistOverlapResult(
        val score: Double,
        val isOfficialChannel: Boolean,
    )

    private fun extractExpectedArtists(expected: TrackSpec): List<String> {
        val out = LinkedHashSet<String>()
        for (artist in expected.artists) {
            val trimmed = artist.trim()
            if (trimmed.isNotEmpty()) out += trimmed
        }
        // Also extract featured artists embedded in title e.g. "Song (feat. Post Malone)"
        INLINE_FEAT_EXTRACT.findAll(expected.title).forEach { m ->
            val rawFeat = m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
            if (rawFeat.isNotEmpty()) {
                splitArtistSegments(rawFeat).forEach { seg ->
                    if (seg.isNotBlank()) out += seg
                }
            }
        }
        return out.toList()
    }

    private fun evaluateArtistOverlap(
        expectedArtists: List<String>,
        candidateArtists: List<String>,
        candidateTitle: String,
    ): ArtistOverlapResult? {
        val expectedSegments =
            expectedArtists
                .flatMap { raw ->
                    val cleaned = stripChannelSuffixes(raw).first
                    buildList {
                        val full = normalizeUnicode(cleaned)
                        if (full.isNotEmpty()) add(full)
                        splitArtistSegments(cleaned).map(::normalizeUnicode).filterTo(this) { it.isNotEmpty() }
                    }
                }.distinct()
        if (expectedSegments.isEmpty()) {
            // Rare malformed metadata with no artist at all -> allow neutral artist score so title+duration decide.
            return ArtistOverlapResult(score = 0.60, isOfficialChannel = false)
        }

        val primaryExpected = expectedSegments.first()
        val secondaryExpected = expectedSegments.drop(1)

        var isOfficial = false
        val candidateSegments = mutableListOf<String>()
        for (artist in candidateArtists) {
            val (cleaned, official) = stripChannelSuffixes(artist)
            if (official) isOfficial = true
            val full = normalizeUnicode(cleaned)
            if (full.isNotEmpty()) candidateSegments += full
            splitArtistSegments(cleaned).map(::normalizeUnicode).filterTo(candidateSegments) { it.isNotEmpty() }
        }
        val uniqueCandSegments = candidateSegments.distinct()

        // 1. Primary artist match in candidate artists/channel
        val primaryBest = bestArtistSegmentScore(primaryExpected, uniqueCandSegments)
        if (primaryBest >= 0.78) {
            return ArtistOverlapResult(score = primaryBest, isOfficialChannel = isOfficial)
        }

        // 2. Co-artist / collaboration match in candidate artists/channel
        var coBest = 0.0
        for (sec in secondaryExpected) {
            coBest = maxOf(coBest, bestArtistSegmentScore(sec, uniqueCandSegments))
        }
        if (coBest >= 0.85) {
            return ArtistOverlapResult(score = (coBest * 0.94).coerceAtMost(0.95), isOfficialChannel = isOfficial)
        }

        // 3. Video / upload `"Artist - Title"` prefix match (e.g. "The Weeknd - Blinding Lights")
        val rawPrefix = extractTitlePrefix(candidateTitle)
        if (rawPrefix != null) {
            val prefixSegments =
                buildList {
                    val cleaned = stripChannelSuffixes(rawPrefix).first
                    val full = normalizeUnicode(cleaned)
                    if (full.isNotEmpty()) add(full)
                    splitArtistSegments(cleaned).map(::normalizeUnicode).filterTo(this) { it.isNotEmpty() }
                }.distinct()
            val prefixPrimary = bestArtistSegmentScore(primaryExpected, prefixSegments)
            if (prefixPrimary >= 0.85) {
                return ArtistOverlapResult(score = (prefixPrimary * 0.94).coerceAtMost(0.95), isOfficialChannel = isOfficial)
            }
            for (sec in secondaryExpected) {
                val prefixCo = bestArtistSegmentScore(sec, prefixSegments)
                if (prefixCo >= 0.90) {
                    return ArtistOverlapResult(score = (prefixCo * 0.90).coerceAtMost(0.92), isOfficialChannel = isOfficial)
                }
            }
        }

        return null
    }

    private fun bestArtistSegmentScore(
        expectedNorm: String,
        candidateSegments: List<String>,
    ): Double {
        var best = 0.0
        for (cand in candidateSegments) {
            best = maxOf(best, singleArtistSimilarity(expectedNorm, cand))
            if (best >= 1.0) return 1.0
        }
        return best
    }

    private fun singleArtistSimilarity(
        expectedNorm: String,
        candidateNorm: String,
    ): Double {
        if (expectedNorm.isEmpty() || candidateNorm.isEmpty()) return 0.0
        if (expectedNorm == candidateNorm) return 1.0

        val compactExp = expectedNorm.replace(" ", "")
        val compactCand = candidateNorm.replace(" ", "")
        if (compactExp.length >= 4 && compactExp == compactCand) return 0.98

        val expTokens = tokensOf(expectedNorm)
        val candTokens = tokensOf(candidateNorm)
        if (expTokens.isEmpty() || candTokens.isEmpty()) return 0.0

        val expNums = expTokens.filter { it.any(Char::isDigit) }
        val candNums = candTokens.filter { it.any(Char::isDigit) }
        if (expNums != candNums) return 0.0

        // Single-token artist: guard short names (<=3 chars like "SZA", "BTS") against partial matches;
        // longer names allow only harmless channel suffixes (e.g. "coldplay official").
        if (expTokens.size == 1) {
            val single = expTokens[0]
            val candSet = candTokens.toSet()
            if (single in candSet) {
                val extras = candSet - single
                if (extras.isEmpty()) return 1.0
                if (single.length > 3 && extras.all { it in CHANNEL_HARMLESS_TOKENS }) return 0.95
                // Reject "The Weeknd Cover Band" / "Coldplay Tribute" / "Adele Piano"
                return 0.0
            }
            return if (single.length >= 5 && candTokens.size == 1) diceBigrams(expectedNorm, candidateNorm) else 0.0
        }

        // Multi-token artist: require all significant tokens to be covered without non-harmless tribute words.
        val significant = expTokens.filter { it.length >= 2 }.ifEmpty { expTokens }
        val candSet = candTokens.toSet()
        if (significant.all { it in candSet }) {
            val extras = candSet - expTokens.toSet()
            return if (extras.isEmpty() || extras.all { it in CHANNEL_HARMLESS_TOKENS }) {
                0.98
            } else if (extras.size <= 2) {
                // e.g. "The Weeknd and Ariana Grande" merged in a single segment
                0.88
            } else {
                0.0
            }
        }

        val dice = diceBigrams(expectedNorm, candidateNorm)
        return if (dice >= 0.82 && abs(expTokens.size - candTokens.size) <= 1) dice else 0.0
    }

    private fun evaluateTitleSimilarity(
        expectedRaw: String,
        candidateRaw: String,
        expectedArtists: List<String>,
        candidateArtists: List<String>,
        expectedAlbum: String?,
    ): Double? {
        val cleanedExp = stripHarmlessNoise(expectedRaw)
        val candNoPrefix = stripMatchingArtistPrefix(candidateRaw, expectedArtists, candidateArtists)
        val cleanedCandNoNoise = stripHarmlessNoise(candNoPrefix)
        val cleanedCand = stripMatchingAlbumSuffix(cleanedCandNoNoise, expectedAlbum)

        val expNorm = normalizeUnicode(cleanedExp)
        val candNorm = normalizeUnicode(cleanedCand)
        if (expNorm.isEmpty() || candNorm.isEmpty()) return null

        if (expNorm == candNorm) return 1.0

        val expTokens = tokensOf(expNorm)
        val candTokens = tokensOf(candNorm)
        if (expTokens.isEmpty() || candTokens.isEmpty()) return null
        if (expTokens == candTokens) return 1.0

        val expNums = expTokens.filter { it.any(Char::isDigit) }
        val candNums = candTokens.filter { it.any(Char::isDigit) }
        if (expNums != candNums) return null

        val expCompact = expNorm.replace(" ", "")
        val candCompact = candNorm.replace(" ", "")
        if (expCompact.length >= 4 && expCompact == candCompact) return 0.98

        val expCounts = expTokens.groupingBy { it }.eachCount()
        val candCounts = candTokens.groupingBy { it }.eachCount()
        var overlap = 0
        for ((tok, cnt) in expCounts) {
            overlap += minOf(cnt, candCounts[tok] ?: 0)
        }
        val recall = overlap.toDouble() / expTokens.size.toDouble()
        val precision = overlap.toDouble() / candTokens.size.toDouble()
        val tokenF1 = if (precision + recall > 0.0) (2.0 * precision * recall) / (precision + recall) else 0.0
        val dice = diceBigrams(expNorm, candNorm)

        // Short titles (1-2 tokens, e.g. "Stay", "Halo", "One"): strict check to block false positives
        // like "Stay" matching "Stay With Me Tonight", while allowing minor spelling/script variants.
        if (expTokens.size <= 2) {
            if (recall >= 0.99 && precision >= 0.99) return 1.0
            if (dice >= 0.85 && abs(expTokens.size - candTokens.size) <= 1) return dice
            return null
        }

        val combined = (0.60 * tokenF1 + 0.40 * dice).coerceIn(0.0, 1.0)
        if (recall < 0.65 || precision < 0.60 || combined < 0.62) return null
        return combined
    }

    private fun stripHarmlessNoise(raw: String): String {
        var s = raw.trim()
        var prev: String
        do {
            prev = s
            s = HARMLESS_PAREN_TAG.replace(s, " ").trim()
            s = TRAILING_HYPHEN_NOISE.replace(s, "").trim()
            s = TRAILING_FEAT_OR_PROD.replace(s, "").trim()
        } while (s != prev)
        return s.trim()
    }

    private fun stripMatchingArtistPrefix(
        candidateRaw: String,
        expectedArtists: List<String>,
        candidateArtists: List<String>,
    ): String {
        val match = TITLE_ARTIST_PREFIX_SEPARATOR.find(candidateRaw) ?: return candidateRaw
        val prefix = candidateRaw.substring(0, match.range.first).trim()
        val rest = candidateRaw.substring(match.range.last + 1).trim()
        if (prefix.isEmpty() || rest.isEmpty()) return candidateRaw

        val prefixSegments =
            buildList {
                val cleaned = stripChannelSuffixes(prefix).first
                val full = normalizeUnicode(cleaned)
                if (full.isNotEmpty()) add(full)
                splitArtistSegments(cleaned).map(::normalizeUnicode).filterTo(this) { it.isNotEmpty() }
            }.distinct()

        val knownArtists =
            (expectedArtists + candidateArtists)
                .flatMap { raw ->
                    val cleaned = stripChannelSuffixes(raw).first
                    buildList {
                        val full = normalizeUnicode(cleaned)
                        if (full.isNotEmpty()) add(full)
                        splitArtistSegments(cleaned).map(::normalizeUnicode).filterTo(this) { it.isNotEmpty() }
                    }
                }.distinct()

        val prefixIsArtist =
            prefixSegments.any { seg ->
                knownArtists.any { known -> singleArtistSimilarity(known, seg) >= 0.85 }
            }
        return if (prefixIsArtist) rest else candidateRaw
    }

    private fun stripMatchingAlbumSuffix(
        cleanedCandidate: String,
        expectedAlbum: String?,
    ): String {
        if (expectedAlbum.isNullOrBlank()) return cleanedCandidate
        val normAlbum = SpotifyMapper.normalizeAlbumTitle(expectedAlbum)
        if (normAlbum.isEmpty()) return cleanedCandidate

        var s = cleanedCandidate.trim()
        val parenMatch = Regex("""\s*[\(\[]\s*(?:from\s+)?([^)\]]+)\s*[\)\]]\s*$""", RegexOption.IGNORE_CASE).find(s)
        if (parenMatch != null) {
            if (SpotifyMapper.normalizeAlbumTitle(parenMatch.groupValues[1]) == normAlbum) {
                val stripped = s.substring(0, parenMatch.range.first).trim()
                if (stripped.isNotEmpty()) s = stripped
            }
        }
        return s
    }

    private fun albumsMatch(a: String, b: String): Boolean {
        val na = SpotifyMapper.normalizeAlbumTitle(a)
        val nb = SpotifyMapper.normalizeAlbumTitle(b)
        if (na.isEmpty() || nb.isEmpty()) return false
        return na == nb || diceBigrams(na, nb) >= 0.82
    }

    private fun extractTitlePrefix(rawTitle: String): String? {
        val match = TITLE_ARTIST_PREFIX_SEPARATOR.find(rawTitle) ?: return null
        val prefix = rawTitle.substring(0, match.range.first).trim()
        val rest = rawTitle.substring(match.range.last + 1).trim()
        if (prefix.isEmpty() || rest.isEmpty()) return null
        return prefix
    }

    private fun stripChannelSuffixes(raw: String): Pair<String, Boolean> {
        var s = raw.trim()
        var official = false
        if (CHANNEL_TOPIC_SUFFIX.containsMatchIn(s)) {
            s = CHANNEL_TOPIC_SUFFIX.replace(s, "")
            official = true
        }
        if (CHANNEL_VEVO_SUFFIX.containsMatchIn(s)) {
            s = CHANNEL_VEVO_SUFFIX.replace(s, "")
            official = true
        }
        if (CHANNEL_OFFICIAL_SUFFIX.containsMatchIn(s)) {
            s = CHANNEL_OFFICIAL_SUFFIX.replace(s, "")
            official = true
        }
        return s.trim() to official
    }

    private fun splitArtistSegments(raw: String): List<String> {
        val cleaned = stripChannelSuffixes(raw).first
        if (cleaned.isBlank()) return emptyList()
        val primaryParts = MULTI_ARTIST_SPLIT.split(cleaned)
        val out = mutableListOf<String>()
        for (part in primaryParts) {
            val subParts = COLLAB_X_SPLIT.split(part)
            for (sp in subParts) {
                val trimmed = sp.trim()
                if (trimmed.isNotEmpty()) out += trimmed
            }
        }
        return out
    }

    private fun foldForVariantCheck(raw: String): String {
        if (raw.isBlank()) return ""
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val nfkd = Normalizer.normalize(nfkc, Normalizer.Form.NFKD)
        val stripped =
            buildString(nfkd.length) {
                for (ch in nfkd) {
                    val keepKanaVoice = ch == '\u3099' || ch == '\u309A'
                    if (keepKanaVoice || Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                        append(ch)
                    }
                }
            }
        return Normalizer.normalize(stripped, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }

    private fun normalizeUnicode(raw: String): String {
        if (raw.isBlank()) return ""
        return foldForVariantCheck(raw)
            .replace('$', 's')
            .replace('&', ' ')
            .replace(NON_ALNUM_UNICODE, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
    }

    private fun tokensOf(normalized: String): List<String> =
        if (normalized.isEmpty()) emptyList() else normalized.split(' ').filter { it.isNotEmpty() }

    private fun diceBigrams(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val ba = a.windowed(2).toSet()
        val bb = b.windowed(2).toSet()
        val inter = ba.count { it in bb }
        return (2.0 * inter) / (ba.size + bb.size)
    }
}
