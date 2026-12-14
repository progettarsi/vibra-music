/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.spotify

import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import java.text.Normalizer
import java.util.Locale

/**
 * Utility object for creating search queries and computing Unicode/Kana-safe
 * similarity scores across Spotify and YouTube Music metadata.
 */
object SpotifyMapper {
    private val FEAT_PATTERN = Regex("\\((?:feat\\.|ft\\.|featuring).*?\\)", RegexOption.IGNORE_CASE)
    private val BRACKET_PATTERN = Regex("\\[.*?]")
    private val REMASTER_PATTERN = Regex("\\(.*?remaster.*?\\)", RegexOption.IGNORE_CASE)
    private val REMIX_PATTERN = Regex("\\(.*?remix.*?\\)", RegexOption.IGNORE_CASE)
    private val NOISE_PAREN_PATTERN =
        Regex(
            "\\((?:official\\s*(?:music\\s*)?video|official\\s*audio|lyric\\s*video|audio|explicit|clean|radio\\s*edit|single\\s*version|album\\s*version)\\)",
            RegexOption.IGNORE_CASE,
        )
    private val TOPIC_SUFFIX_PATTERN = Regex("\\s*-\\s*topic$", RegexOption.IGNORE_CASE)
    private val EDITION_PAREN_PATTERN =
        Regex(
            "\\((?:deluxe|expanded|special|collector'?s|anniversary|bonus\\s*track|super\\s*deluxe|platinum|complete|remaster(?:ed)?|explicit|clean)[^)]*\\)",
            RegexOption.IGNORE_CASE,
        )
    // Vibra: preserve all Unicode letters & digits (CJK, Kana, Hangul, Cyrillic, Arabic, Greek, Latin).
    private val NON_ALNUM_UNICODE_PATTERN = Regex("[^\\p{L}\\p{N}\\s]")
    private val MULTI_SPACE_PATTERN = Regex("\\s+")

    private const val NORM_CACHE_MAX_SIZE = 512
    private const val EARLY_EXIT_THRESHOLD = 0.95

    private val cacheLock = Any()

    /** Bounded, thread-safe LRU cache for normalized strings. */
    private val normalizeCache =
        object : LinkedHashMap<String, String>(NORM_CACHE_MAX_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > NORM_CACHE_MAX_SIZE
        }

    /** Bounded, thread-safe LRU cache for pre-computed bigram sets. */
    private val bigramCache =
        object : LinkedHashMap<String, Set<String>>(NORM_CACHE_MAX_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Set<String>>?): Boolean =
                size > NORM_CACHE_MAX_SIZE
        }

    data class PrecomputedTrack(
        val normalizedTitle: String,
        val titleBigrams: Set<String>,
        val normalizedArtist: String,
        val artistBigrams: Set<String>,
        val durationMs: Int,
        val rawTitle: String = normalizedTitle,
        val rawArtists: List<String> = listOf(normalizedArtist).filter { it.isNotBlank() },
        val rawAlbum: String? = null,
    )

    fun buildSearchQuery(track: SpotifyTrack): String {
        val artist = track.artists.firstOrNull()?.name.orEmpty()
        val title = track.name
        return if (artist.isEmpty()) title else "$artist $title"
    }

    fun buildCleanSearchQuery(track: SpotifyTrack): String {
        val artist = track.artists.firstOrNull()?.name?.trim().orEmpty()
        val title = SpotifyTrackScorer.cleanTitleForSearch(track.name)
        return listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
    }

    fun buildAlbumSearchQuery(track: SpotifyTrack): String? {
        val albumName = track.album?.name?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val cleanAlbum = normalizeAlbumTitle(albumName)
        if (cleanAlbum.isBlank()) return null
        val base = buildCleanSearchQuery(track)
        if (base.isBlank()) return null
        return "$base $cleanAlbum"
    }

    fun getPlaylistThumbnail(playlist: SpotifyPlaylist): String? =
        playlist.images.let { images ->
            images.firstOrNull { it.width in 200..400 }?.url
                ?: images.firstOrNull()?.url
        }

    fun getTrackThumbnail(track: SpotifyTrack): String? =
        track.album?.images?.let { images ->
            images.firstOrNull { it.width in 200..400 }?.url
                ?: images.firstOrNull()?.url
        }

    fun precompute(
        title: String,
        artist: String,
        durationMs: Int,
        artists: List<String> = listOf(artist).filter { it.isNotBlank() },
        album: String? = null,
    ): PrecomputedTrack {
        val normTitle = cachedNormalize(title)
        val normArtist = cachedNormalize(artist)
        return PrecomputedTrack(
            normalizedTitle = normTitle,
            titleBigrams = cachedBigrams(normTitle),
            normalizedArtist = normArtist,
            artistBigrams = cachedBigrams(normArtist),
            durationMs = durationMs,
            rawTitle = title,
            rawArtists = artists,
            rawAlbum = album,
        )
    }

    fun matchScore(
        spotifyTitle: String,
        spotifyArtist: String,
        spotifyDurationMs: Int,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Int?,
    ): Double =
        matchScorePrecomputed(
            precomputed = precompute(spotifyTitle, spotifyArtist, spotifyDurationMs),
            candidateTitle = candidateTitle,
            candidateArtist = candidateArtist,
            candidateDurationSec = candidateDurationSec,
        )

    fun matchScorePrecomputed(
        precomputed: PrecomputedTrack,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Int?,
        candidateAlbum: String? = null,
        isVideo: Boolean = false,
    ): Double =
        SpotifyTrackScorer.evaluate(
            expected =
                SpotifyTrackScorer.TrackSpec(
                    title = precomputed.rawTitle,
                    artists = precomputed.rawArtists,
                    album = precomputed.rawAlbum,
                    durationMs = precomputed.durationMs,
                ),
            candidate =
                SpotifyTrackScorer.CandidateSpec(
                    title = candidateTitle,
                    artists = listOf(candidateArtist).filter { it.isNotBlank() },
                    album = candidateAlbum,
                    durationSec = candidateDurationSec,
                    isVideo = isVideo,
                ),
            minThreshold = 0.0,
        ).score

    /** Scores two artist names with Kana-safe Unicode normalization. */
    fun artistMatchScore(
        firstName: String,
        secondName: String,
    ): Double {
        val a = normalizeArtist(firstName)
        val b = normalizeArtist(secondName)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return stringSimilarity(a, cachedBigrams(a), b, cachedBigrams(b))
    }

    /** Scores two albums by title (with edition suffix stripping), primary artist, and optional year. */
    fun albumMatchScore(
        titleA: String,
        artistA: String,
        yearA: Int?,
        titleB: String,
        artistB: String,
        yearB: Int?,
    ): Double {
        val normTitleA = normalizeAlbumTitle(titleA)
        val normTitleB = normalizeAlbumTitle(titleB)
        if (normTitleA.isEmpty() || normTitleB.isEmpty()) return 0.0
        val titleScore = stringSimilarity(normTitleA, cachedBigrams(normTitleA), normTitleB, cachedBigrams(normTitleB))

        val normArtistA = normalizeArtist(artistA)
        val normArtistB = normalizeArtist(artistB)
        val artistScore =
            if (normArtistA.isEmpty() || normArtistB.isEmpty()) {
                0.5
            } else {
                stringSimilarity(normArtistA, cachedBigrams(normArtistA), normArtistB, cachedBigrams(normArtistB))
            }

        val yearScore =
            when {
                yearA == null || yearB == null -> 0.7
                yearA == yearB -> 1.0
                kotlin.math.abs(yearA - yearB) == 1 -> 0.85
                else -> 0.0
            }
        return titleScore * 0.55 + artistScore * 0.35 + yearScore * 0.10
    }

    /** Normalized key for artist fusion and local lookup. */
    fun normalizeArtist(name: String): String =
        normalizeUnicodeText(name.replace(TOPIC_SUFFIX_PATTERN, ""))

    /** Normalized key for album fusion (strips edition/remaster tags). */
    fun normalizeAlbumTitle(title: String): String =
        normalizeUnicodeText(
            title
                .replace(EDITION_PAREN_PATTERN, "")
                .replace(BRACKET_PATTERN, ""),
        )

    /** Normalized key for playlist name comparison during smart fusion. */
    fun normalizePlaylistName(name: String): String = normalizeUnicodeText(name)

    fun earlyExitThreshold(): Double = EARLY_EXIT_THRESHOLD

    private fun durationScore(
        spotifyDurationMs: Int,
        candidateDurationSec: Int?,
    ): Double {
        if (candidateDurationSec == null || candidateDurationSec <= 0 || spotifyDurationMs <= 0) return 0.5
        val diff = kotlin.math.abs(spotifyDurationMs / 1000 - candidateDurationSec)
        return when {
            diff <= 2 -> 1.0
            diff <= 5 -> 0.8
            diff <= 10 -> 0.5
            diff <= 30 -> 0.2
            else -> 0.0
        }
    }

    private fun cachedNormalize(title: String): String {
        synchronized(cacheLock) {
            normalizeCache[title]?.let { return it }
        }
        val normalized = normalizeTitle(title)
        synchronized(cacheLock) {
            normalizeCache[title] = normalized
        }
        return normalized
    }

    private fun cachedBigrams(normalized: String): Set<String> {
        synchronized(cacheLock) {
            bigramCache[normalized]?.let { return it }
        }
        val bigrams = if (normalized.length < 2) emptySet() else normalized.windowed(2).toSet()
        synchronized(cacheLock) {
            bigramCache[normalized] = bigrams
        }
        return bigrams
    }

    /**
     * Kana-safe Unicode normalization:
     * 1. Full NFKC normalizes fullwidth ASCII, ligatures, AND halfwidth katakana (e.g. `ｶﾞ` -> `ガ`).
     * 2. NFKD decomposes diacritics on Latin/European scripts.
     * 3. Strips `Mn` combining marks EXCEPT Japanese kana dakuten/handakuten (`\u3099`, `\u309A`)
     *    so voiced kana stay distinct (`が` != `か`, `ば` != `ぱ` != `は`).
     * 4. Recomposes to NFC so kana & Hangul stay canonical.
     */
    fun normalizeUnicodeText(input: String): String {
        val nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC)
        val nfkd = Normalizer.normalize(nfkc, Normalizer.Form.NFKD)
        val filtered =
            buildString(nfkd.length) {
                for (ch in nfkd) {
                    val keepKanaVoice = ch == '\u3099' || ch == '\u309A'
                    if (keepKanaVoice || Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                        append(ch)
                    }
                }
            }
        return Normalizer
            .normalize(filtered, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
            .replace(NON_ALNUM_UNICODE_PATTERN, " ")
            .replace(MULTI_SPACE_PATTERN, " ")
            .trim()
    }

    fun normalizeTitle(title: String): String =
        normalizeUnicodeText(
            title
                .replace(FEAT_PATTERN, "")
                .replace(BRACKET_PATTERN, "")
                .replace(NOISE_PAREN_PATTERN, "")
                .replace(REMASTER_PATTERN, "")
                .replace(REMIX_PATTERN, "")
                .replace(TOPIC_SUFFIX_PATTERN, ""),
        )

    private fun stringSimilarity(
        a: String,
        bigramsA: Set<String>,
        b: String,
        bigramsB: Set<String>,
    ): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (bigramsA.isEmpty() || bigramsB.isEmpty()) return 0.0
        val intersection = bigramsA.count { it in bigramsB }
        return (2.0 * intersection) / (bigramsA.size + bigramsB.size)
    }
}
