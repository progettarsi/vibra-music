/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Multi-step normalized representation of a track or album query.
 *
 * Separates packaging noise (YouTube channel suffixes, Official Video/Audio, Lyrics, HD/4K,
 * Explicit) from meaningful recording editions (Remix, Live, Acoustic, Instrumental,
 * Taylor's Version, Sped Up, Slowed) so providers can run a strict exact search first and a
 * controlled relaxed fallback without introducing false positives.
 */
data class NormalizedArtworkQuery(
    val mediaId: String,
    val rawTitle: String,
    val cleanTitle: String,
    val baseTitle: String,
    val leadArtist: String,
    val artists: List<String>,
    val cleanAlbum: String?,
    val baseAlbum: String?,
    val durationSec: Int?,
    val isrc: String?,
    val spotifyTrackId: String?,
    val recordingQualifiers: Set<String>,
) {
    val isIdentifiable: Boolean
        get() = cleanTitle.isNotBlank() && leadArtist.isNotBlank()

    /** Distinct search queries in descending order of specificity. */
    fun searchSteps(): List<SearchStep> {
        if (!isIdentifiable) return emptyList()
        val steps = ArrayList<SearchStep>(3)
        if (!cleanAlbum.isNullOrBlank()) {
            steps += SearchStep(title = cleanTitle, artist = leadArtist, album = cleanAlbum, isRelaxed = false)
        }
        steps += SearchStep(title = cleanTitle, artist = leadArtist, album = null, isRelaxed = false)
        if (baseTitle.isNotBlank() && baseTitle != cleanTitle) {
            steps += SearchStep(title = baseTitle, artist = leadArtist, album = null, isRelaxed = true)
        }
        return steps.distinctBy { "${it.title.lowercase(Locale.ROOT)}|${it.artist.lowercase(Locale.ROOT)}|${it.album.orEmpty().lowercase(Locale.ROOT)}" }
    }

    data class SearchStep(
        val title: String,
        val artist: String,
        val album: String?,
        val isRelaxed: Boolean,
    )
}

/**
 * Deterministic metadata normalizer and anti-false-positive validator for animated artwork lookups.
 */
object ArtworkQueryNormalizer {
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val NON_ALNUM_SPACE = Regex("[^\\p{L}\\p{N}\\s]")
    private val MULTI_SPACE = Regex("\\s+")
    private val BRACKETS = Regex("""[(\[]([^)\]]*)[)\]]""")
    private val TRAILING_SEPARATOR = Regex("""\s[-–—|]\s""")
    private val CHANNEL_NOISE =
        Regex(
            """(?:\s*[-–—]\s*Topic|\s+Official(?:\s+Music)?|\s*VEVO)\s*$""",
            RegexOption.IGNORE_CASE,
        )
    private val INLINE_FEAT =
        Regex(
            """(?<=\S)\s+(?:feat\.?|ft\.?|featuring|with)\s+.+$""",
            RegexOption.IGNORE_CASE,
        )
    private val REMASTER_BRACKET =
        Regex(
            """\b(?:(?:19|20)\d{2}\s+)?remaster(?:ed)?(?:\s+(?:version|edition|mix|(?:19|20)\d{2}))?\b""",
            RegexOption.IGNORE_CASE,
        )
    private val ALBUM_EDITION_SUFFIX =
        Regex(
            """\s*(?:[\(\[][^)\]]*\b(?:deluxe|expanded|super\s+deluxe|complete|anniversary|collector'?s?|special|bonus\s+track|explicit|clean|standard|remaster(?:ed)?|tour|platinum|ultimate|international|digital|target|spotify)\b[^)\]]*[\)\]]|\s*[-–—]\s*(?:single|ep|deluxe(?:\s+edition)?|expanded(?:\s+edition)?|remaster(?:ed)?(?:\s+(?:19|20)\d{2})?))\s*$""",
            RegexOption.IGNORE_CASE,
        )
    private val ARTIST_SPLIT =
        Regex(
            """\s*[,;&]\s*|\s+[x×]\s+|\s+\b(?:feat\.?|ft\.?|featuring|with)\b\s+""",
            RegexOption.IGNORE_CASE,
        )

    private val PACKAGING_WORDS =
        setOf(
            "official", "music", "video", "audio", "lyrics", "lyric", "visualizer", "visualiser",
            "hd", "hq", "4k", "8k", "1080p", "explicit", "clean", "full", "song", "mv", "m", "v",
            "clip", "vevo", "topic", "with", "version", "original", "album", "track",
        )

    private val RECORDING_QUALIFIERS =
        setOf(
            "remix", "live", "acoustic", "unplugged", "instrumental", "karaoke", "acapella",
            "sped", "slowed", "reverb", "nightcore", "radio", "edit", "demo", "cover", "mashup",
            "taylor", "taylors", "orchestral", "symphonic", "stripped", "session", "sessions",
            "dub", "club", "extended", "vip", "rework", "bootleg", "lofi", "chopped",
        )

    private const val MIN_TITLE_SIMILARITY = 0.86
    private const val MAX_DURATION_DELTA_STRICT_SEC = 12
    private const val MAX_DURATION_DELTA_RELAXED_SEC = 18

    fun fold(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace("'", "")
            .replace("’", "")
            .replace(NON_ALNUM_SPACE, " ")
            .replace(MULTI_SPACE, " ")
            .trim()

    fun cleanArtistName(raw: String): String {
        var cleaned = raw.trim()
        while (true) {
            val next = CHANNEL_NOISE.replace(cleaned, "").trim()
            if (next == cleaned) break
            cleaned = next
        }
        return cleaned
    }

    fun extractArtists(rawArtists: List<String>, rawTitle: String = ""): List<String> {
        val result = LinkedHashSet<String>()
        for (credit in rawArtists) {
            val scrubbed = cleanArtistName(credit)
            if (scrubbed.isBlank()) continue
            val parts =
                scrubbed
                    .replace('(', ' ')
                    .replace(')', ' ')
                    .replace('[', ' ')
                    .replace(']', ' ')
                    .split(ARTIST_SPLIT)
                    .map(::cleanArtistName)
                    .filter { it.isNotBlank() }
            if (parts.isEmpty()) result += scrubbed else result.addAll(parts)
        }
        // Also pull featured artists out of brackets like "(feat. Daft Punk)" so multi-artist comparisons work.
        for (match in BRACKETS.findAll(rawTitle)) {
            val inner = match.groupValues[1].trim()
            val featMatch = Regex("""^(?:feat\.?|ft\.?|featuring|with)\s+(.+)$""", RegexOption.IGNORE_CASE).find(inner)
            if (featMatch != null) {
                featMatch.groupValues[1]
                    .split(ARTIST_SPLIT)
                    .map(::cleanArtistName)
                    .filter { it.isNotBlank() }
                    .forEach { result += it }
            }
        }
        return result.toList()
    }

    /** Strips YTM packaging noise and featuring clauses while preserving readable casing for API queries. */
    fun scrubTitle(rawTitle: String, artists: List<String> = emptyList(), stripRemaster: Boolean = false): String {
        var text = rawTitle.trim()
        // Strip leading "Artist - " prefix if it matches a known artist.
        val dash = Regex("""\s[-–—]\s""").find(text)
        if (dash != null && artists.isNotEmpty()) {
            val prefixFold = fold(text.substring(0, dash.range.first))
            val matchesArtist =
                artists.map(::fold).any { a ->
                    a.isNotEmpty() && (prefixFold == a || prefixFold.contains(a) || a.contains(prefixFold))
                }
            if (prefixFold.isNotEmpty() && matchesArtist) {
                text = text.substring(dash.range.last + 1).trim()
            }
        }
        text =
            BRACKETS.replace(text) { match ->
                val rawInner = match.groupValues[1].trim()
                val innerFold = fold(rawInner)
                when {
                    innerFold.isBlank() -> " "
                    isPackagingNoise(innerFold) -> " "
                    innerFold.startsWith("feat ") ||
                        innerFold.startsWith("ft ") ||
                        innerFold.startsWith("featuring ") ||
                        innerFold.startsWith("with ") -> " "
                    stripRemaster && isBenignRemaster(rawInner) -> " "
                    else -> " ($rawInner) "
                }
            }
        val segments = text.split(TRAILING_SEPARATOR)
        if (segments.size > 1) {
            text =
                segments.filterIndexed { idx, seg ->
                    if (idx == 0) {
                        true
                    } else {
                        val segFold = fold(seg)
                        !isPackagingNoise(segFold) && !(stripRemaster && isBenignRemaster(seg))
                    }
                }.joinToString(" - ")
        }
        text = INLINE_FEAT.replace(text, "")
        if (stripRemaster) {
            text = REMASTER_BRACKET.replace(text, " ")
        }
        return text
            .replace(MULTI_SPACE, " ")
            .trim()
            .trim('-', '–', '—', '|', '"', '\'', '“', '”')
            .trim()
    }

    fun scrubAlbum(rawAlbum: String?, stripEditions: Boolean = false): String? {
        val trimmed = rawAlbum?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (!stripEditions) {
            return trimmed
                .replace(Regex("""\s*[-–—]\s*(?:single|ep)\s*$""", RegexOption.IGNORE_CASE), "")
                .replace(MULTI_SPACE, " ")
                .trim()
                .takeIf { it.isNotBlank() }
        }
        var current = trimmed
        while (true) {
            val next = ALBUM_EDITION_SUFFIX.replace(current, "").trim()
            if (next == current) break
            current = next
        }
        return current
            .replace(MULTI_SPACE, " ")
            .trim()
            .takeIf { it.isNotBlank() }
    }

    fun normalize(query: CanvasQuery): NormalizedArtworkQuery {
        val artists = extractArtists(query.artists, query.title)
        val cleanTitle = scrubTitle(query.title, artists, stripRemaster = false)
        val baseTitle = scrubTitle(query.title, artists, stripRemaster = true)
        val cleanAlbum = scrubAlbum(query.album, stripEditions = false)
        val baseAlbum = scrubAlbum(query.album, stripEditions = true)
        val qualifiers = extractRecordingQualifiers(cleanTitle)
        return NormalizedArtworkQuery(
            mediaId = query.mediaId,
            rawTitle = query.title,
            cleanTitle = cleanTitle,
            baseTitle = baseTitle.ifBlank { cleanTitle },
            leadArtist = artists.firstOrNull().orEmpty(),
            artists = artists,
            cleanAlbum = cleanAlbum,
            baseAlbum = baseAlbum,
            durationSec = query.durationSec?.takeIf { it > 0 },
            isrc = query.isrc?.trim()?.takeIf { it.isNotBlank() },
            spotifyTrackId = query.spotifyTrackId?.trim()?.takeIf { it.isNotBlank() },
            recordingQualifiers = qualifiers,
        )
    }

    /**
     * Validates a provider candidate against a normalized query with edition-aware album tolerance
     * (e.g. "After Hours" matches "After Hours (Deluxe)"), benign remaster tolerance, and
     * optional duration verification while strictly rejecting different recordings (Remix/Live/etc.)
     * or different artists.
     */
    fun accepts(
        query: NormalizedArtworkQuery,
        candidate: CanvasCandidate,
        allowAlbumFallback: Boolean = false,
    ): Boolean {
        val candArtist = candidate.artist ?: return false
        val candArtists = extractArtists(listOf(candArtist), candidate.title.orEmpty()).map(::fold).filter { it.isNotBlank() }
        val wantArtists = query.artists.map(::fold).filter { it.isNotBlank() }
        if (!artistsMatch(wantArtists, candArtists)) return false

        // Duration guard when both sides provide duration (skip for pure album-level fallback).
        if (!candidate.albumFallback && query.durationSec != null && candidate.durationSec != null && candidate.durationSec > 0) {
            val delta = abs(query.durationSec - candidate.durationSec)
            val maxDelta = if (query.recordingQualifiers.isEmpty()) MAX_DURATION_DELTA_RELAXED_SEC else MAX_DURATION_DELTA_STRICT_SEC
            if (delta > maxDelta) return false
        }

        if (candidate.albumFallback) {
            if (!allowAlbumFallback) return false
            val wantAlbum = query.baseAlbum ?: query.cleanAlbum
            val gotAlbum = candidate.album
            if (gotAlbum.isNullOrBlank()) return false
            if (!wantAlbum.isNullOrBlank()) {
                return albumsMatch(wantAlbum, gotAlbum, strict = false)
            }
            // When the track has no album metadata, accept an album-level clip only if the album
            // itself is the single bearing the track's own title (never an unrelated album by the artist).
            return query.recordingQualifiers.isEmpty() &&
                (titlesEquivalent(query.cleanTitle, gotAlbum) || titlesEquivalent(query.baseTitle, gotAlbum))
        }

        val candTitleRaw = candidate.title ?: return false
        val candClean = scrubTitle(candTitleRaw, listOf(candArtist), stripRemaster = false)
        val candBase = scrubTitle(candTitleRaw, listOf(candArtist), stripRemaster = true)

        val candQualifiers = extractRecordingQualifiers(candClean)
        if (query.recordingQualifiers != candQualifiers) return false

        val titleOk =
            titlesEquivalent(query.cleanTitle, candClean) ||
                titlesEquivalent(query.baseTitle, candBase)
        if (!titleOk) return false

        return albumsMatch(query.cleanAlbum, candidate.album, strict = false)
    }

    /** Strict album-level validation allowing Deluxe/Expanded/Remastered equivalence. */
    fun acceptsAlbum(
        wantAlbumTitle: String,
        wantArtists: List<String>,
        candidateAlbum: String?,
        candidateArtist: String?,
    ): Boolean {
        if (candidateAlbum.isNullOrBlank() || candidateArtist.isNullOrBlank()) return false
        val wantArtistsFolded = extractArtists(wantArtists).map(::fold).filter { it.isNotBlank() }
        val gotArtistsFolded = extractArtists(listOf(candidateArtist)).map(::fold).filter { it.isNotBlank() }
        if (!artistsMatch(wantArtistsFolded, gotArtistsFolded)) return false
        return albumsMatch(wantAlbumTitle, candidateAlbum, strict = false)
    }

    fun albumsMatch(want: String?, got: String?, strict: Boolean = false): Boolean {
        val wantClean = scrubAlbum(want, stripEditions = !strict)?.let(::fold).orEmpty()
        val gotClean = scrubAlbum(got, stripEditions = !strict)?.let(::fold).orEmpty()
        if (wantClean.isBlank() || gotClean.isBlank()) return true
        if (wantClean == gotClean) return true
        if (!strict) {
            val wantBase = scrubAlbum(want, stripEditions = true)?.let(::fold).orEmpty()
            val gotBase = scrubAlbum(got, stripEditions = true)?.let(::fold).orEmpty()
            if (wantBase.isNotBlank() && wantBase == gotBase) return true
            if (wantBase.length >= 4 && gotBase.length >= 4 && tokenSimilarity(wantBase, gotBase) >= 0.90) return true
        }
        return false
    }

    internal fun titlesEquivalent(a: String, b: String): Boolean {
        val fa = fold(a)
        val fb = fold(b)
        if (fa.isBlank() || fb.isBlank()) return false
        if (fa == fb) return true
        if (fa.length >= 6 && fb.length >= 6 && tokenSimilarity(fa, fb) >= MIN_TITLE_SIMILARITY) return true
        return false
    }

    internal fun artistsMatch(want: List<String>, got: List<String>): Boolean {
        if (want.isEmpty() || got.isEmpty()) return false
        if (want.first() in got && got.first() in want) {
            val (small, big) = if (want.size <= got.size) want to got else got to want
            if (small.all { it in big }) return true
        }
        // Secondary check: primary artist exact or normalized prefix (handles "The Weeknd" vs "Weeknd" or multi-artist credits).
        val wLead = stripLeadingThe(want.first())
        val gLead = stripLeadingThe(got.first())
        if (wLead.isNotBlank() && wLead == gLead) return true
        val wantStripped = want.map(::stripLeadingThe).filter { it.isNotBlank() }
        val gotStripped = got.map(::stripLeadingThe).filter { it.isNotBlank() }
        if (wantStripped.isNotEmpty() && gotStripped.isNotEmpty() &&
            wantStripped.first() in gotStripped && gotStripped.first() in wantStripped
        ) {
            return true
        }
        return false
    }

    internal fun tokenSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val ta = a.split(' ').filter { it.isNotBlank() }.toSet()
        val tb = b.split(' ').filter { it.isNotBlank() }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val intersection = ta.intersect(tb).size
        return (2.0 * intersection) / (ta.size + tb.size)
    }

    private fun stripLeadingThe(folded: String): String =
        if (folded.startsWith("the ") && folded.length > 4) folded.removePrefix("the ") else folded

    private fun isPackagingNoise(folded: String): Boolean {
        val words = folded.split(' ').filter { it.isNotBlank() }
        return words.isNotEmpty() && words.all { it in PACKAGING_WORDS }
    }

    private fun isBenignRemaster(raw: String): Boolean {
        val f = fold(raw)
        if (!f.contains("remaster")) return false
        val words = f.split(' ').filter { it.isNotBlank() }
        return words.all { w ->
            w == "remaster" ||
                w == "remastered" ||
                w == "version" ||
                w == "edition" ||
                w == "mix" ||
                w == "digital" ||
                w == "audio" ||
                Regex("""^(?:19|20)\d{2}$""").matches(w)
        }
    }

    private fun extractRecordingQualifiers(cleanTitle: String): Set<String> {
        val words = fold(cleanTitle).split(' ').filter { it.isNotBlank() }
        return words.filterTo(LinkedHashSet()) { it in RECORDING_QUALIFIERS }
    }
}
