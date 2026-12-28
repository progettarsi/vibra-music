/*
 * Vibra (2026) — Pure JVM-testable condition evaluator and dynamic token interpolator for Mochy DSL.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy.skin

import androidx.compose.runtime.Immutable

/**
 * Immutable evaluation context for Mochy `when` and `states` expressions.
 */
@Immutable
data class MochyConditionContext(
    val isPlaying: Boolean = false,
    val isLiked: Boolean = false,
    val isShuffle: Boolean = false,
    val isRepeatAll: Boolean = false,
    val isRepeatOne: Boolean = false,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val isLandscape: Boolean = false,
    val hasLyrics: Boolean = false,
    val isLossless: Boolean = false,
    val settings: Map<String, String> = emptyMap(),
    val hasQueue: Boolean = true,
    val hasAbout: Boolean = false,
    val isSinging: Boolean = false,
    val isSeeking: Boolean = false,
) {
    val isRepeatAny: Boolean get() = isRepeatAll || isRepeatOne
}

/** One upcoming queue entry exposed to `{next1..10}` / `{nextNArtist}` / `{nextNLength}` tokens. */
@Immutable
data class MochyTokenTrack(
    val title: String = "",
    val artist: String = "",
    val length: String = "",
)

/**
 * Immutable token dictionary aligned 1:1 with Mochy-Music's `{token}` catalog.
 */
@Immutable
data class MochyTokenValues(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val elapsed: String = "0:00",
    val remaining: String = "-0:00",
    val length: String = "0:00",
    val percent: String = "0",
    val prev: String = "",
    val prevArtist: String = "",
    val prevLength: String = "",
    val next: String = "",
    val nextArtist: String = "",
    val nextLength: String = "",
    val upcomingTracks: List<MochyTokenTrack> = emptyList(),
    val queuePosition: String = "1",
    val queueSize: String = "1",
    val queueLeft: String = "0",
    val line: String = "",
    val nextLine: String = "",
    val prevLine: String = "",
    val translation: String = "",
    val word: String = "",
    val codec: String = "OPUS",
    val kbps: String = "-",
    val quality: String = "Lossy",
    val device: String = "Speaker",
    val volume: String = "50",
    val settings: Map<String, String> = emptyMap(),
    val queueTitle: String = "",
    val sampleRateKhz: String = "48",
    val bits: String = "16",
    val year: String = "",
    val genres: String = "",
    val about: String = "",
)

/**
 * Deterministic, allocation-light evaluator for Mochy DSL `when` conditions and `{token}` strings.
 *
 * Supported syntax:
 * - Built-in flags: `@playing`, `@paused`, `@liked`, `@shuffle`, `@repeat`, `@repeatOne`,
 *   `@hasNext`/`@next`, `@hasPrev`/`@hasPrevious`/`@prev`, `@landscape`, `@portrait`,
 *   `@lyrics`, `@singing`, `@lossless`, `@queue`, `@about`, `@seeking`
 * - Setting comparisons: `key=value`, `key==value`, `key!=value`, `>`, `<`, `>=`, `<=`
 * - Setting truthiness (toggles): `key`, `!key`
 * - Logical operators: `!expr`, `expr1 && expr2`, `expr1 || expr2`
 */
object MochyConditionEvaluator {
    private val TOKEN_REGEX = Regex("""\{(\$?[a-zA-Z0-9_.-]+)\}""")
    private val NEXT_INDEXED_REGEX = Regex("""^next([1-9]|10)(artist|length|title)?$""")
    private val HIGH_FREQ_TIME_TOKENS = setOf("{elapsed}", "{remaining}", "{percent}", "{position}", "{current}")
    private val HIGH_FREQ_LYRICS_TOKENS = setOf("{line}", "{nextline}", "{prevline}", "{translation}", "{word}")
    private val DUPLICATE_SEP_REGEX = Regex("""\s+([-·•—|])\s+(?:[-·•—|]\s+)+""")
    private val LEADING_ORPHAN_SEP_REGEX = Regex("""^\s*[-·•—|]\s+""")
    private val TRAILING_ORPHAN_SEP_REGEX = Regex("""\s+[-·•—|]\s*$""")
    private val ONLY_ORPHAN_SEP_REGEX = Regex("""^\s*[-·•—|]+\s*$""")

    fun evaluate(
        expr: String?,
        ctx: MochyConditionContext,
    ): Boolean {
        val raw = expr?.trim()
        if (raw.isNullOrEmpty()) return true
        val orParts = raw.split("||")
        for (orPart in orParts) {
            val andParts = orPart.split("&&")
            if (andParts.all { evalAtom(it.trim(), ctx) }) {
                return true
            }
        }
        return false
    }

    private fun evalAtom(
        atom: String,
        ctx: MochyConditionContext,
    ): Boolean {
        if (atom.isEmpty()) return true
        if (atom.startsWith("!")) {
            return !evalAtom(atom.substring(1).trim(), ctx)
        }
        val neIdx = atom.indexOf("!=")
        if (neIdx > 0) {
            val key = atom.substring(0, neIdx).trim()
            val expected = atom.substring(neIdx + 2).trim()
            if (isRepeatFlagKey(key)) {
                return !matchesRepeatMode(expected, ctx)
            }
            val actual = resolveSettingOrFlag(key, ctx)
            return !valuesEqual(actual, expected)
        }
        val geIdx = atom.indexOf(">=")
        if (geIdx > 0) {
            return compareNumeric(atom.substring(0, geIdx).trim(), atom.substring(geIdx + 2).trim(), ctx) { a, b -> a >= b - 1e-4 }
        }
        val leIdx = atom.indexOf("<=")
        if (leIdx > 0) {
            return compareNumeric(atom.substring(0, leIdx).trim(), atom.substring(leIdx + 2).trim(), ctx) { a, b -> a <= b + 1e-4 }
        }
        val gtIdx = atom.indexOf('>')
        if (gtIdx > 0) {
            return compareNumeric(atom.substring(0, gtIdx).trim(), atom.substring(gtIdx + 1).trim(), ctx) { a, b -> a > b + 1e-4 }
        }
        val ltIdx = atom.indexOf('<')
        if (ltIdx > 0) {
            return compareNumeric(atom.substring(0, ltIdx).trim(), atom.substring(ltIdx + 1).trim(), ctx) { a, b -> a < b - 1e-4 }
        }
        val eqEqIdx = atom.indexOf("==")
        val eqIdx = if (eqEqIdx > 0) eqEqIdx else atom.indexOf('=')
        if (eqIdx > 0) {
            val key = atom.substring(0, eqIdx).trim()
            val expected = atom.substring(eqIdx + if (eqEqIdx > 0) 2 else 1).trim()
            if (isRepeatFlagKey(key)) {
                return matchesRepeatMode(expected, ctx)
            }
            val actual = resolveSettingOrFlag(key, ctx)
            return valuesEqual(actual, expected)
        }
        if (atom.startsWith("@")) {
            return evalFlag(atom, ctx)
        }
        // Bare setting key: truthy when non-empty and not false/0/off/no (matches Mochy SkinCondition).
        val value = ctx.settings[atom]?.trim()?.lowercase()
        return !value.isNullOrEmpty() && value != "false" && value != "0" && value != "no" && value != "off"
    }

    private fun valuesEqual(
        actual: String,
        expected: String,
    ): Boolean {
        if (actual.equals(expected, ignoreCase = true)) return true
        val actualNum = actual.trim().toDoubleOrNull()
        val expectedNum = expected.trim().toDoubleOrNull()
        if (actualNum != null && expectedNum != null && actualNum.isFinite() && expectedNum.isFinite()) {
            return kotlin.math.abs(actualNum - expectedNum) < 1e-4
        }
        return false
    }

    private fun compareNumeric(
        key: String,
        expectedRaw: String,
        ctx: MochyConditionContext,
        op: (Double, Double) -> Boolean,
    ): Boolean {
        val actualNum = resolveSettingOrFlag(key, ctx).trim().toDoubleOrNull() ?: return false
        val expectedNum = expectedRaw.trim().toDoubleOrNull() ?: return false
        if (!actualNum.isFinite() || !expectedNum.isFinite()) return false
        return op(actualNum, expectedNum)
    }

    private fun isRepeatFlagKey(key: String): Boolean =
        key.equals("@repeat", ignoreCase = true) ||
            key.equals("@repeatmode", ignoreCase = true) ||
            key.equals("@repeat_mode", ignoreCase = true)

    private fun matchesRepeatMode(
        expected: String,
        ctx: MochyConditionContext,
    ): Boolean =
        when (expected.trim().lowercase()) {
            "off", "none", "false", "0" -> !ctx.isRepeatAny
            "one", "single", "track", "2" -> ctx.isRepeatOne
            "all", "queue", "playlist", "1" -> ctx.isRepeatAll
            "on", "true" -> ctx.isRepeatAny
            else -> false
        }

    private fun evalFlag(
        flag: String,
        ctx: MochyConditionContext,
    ): Boolean =
        when (flag.lowercase()) {
            "@playing" -> ctx.isPlaying
            "@paused" -> !ctx.isPlaying
            "@liked", "@favorite", "@favourite" -> ctx.isLiked
            "@notliked", "@unliked" -> !ctx.isLiked
            "@shuffle" -> ctx.isShuffle
            "@noshuffle", "@shuffleoff", "@shuffle_off" -> !ctx.isShuffle
            "@repeat" -> ctx.isRepeatAny
            "@repeatoff", "@repeat_off", "@repeatnone", "@repeat_none", "@norepeat" -> !ctx.isRepeatAny
            "@repeatone", "@repeat_one" -> ctx.isRepeatOne
            "@repeatall", "@repeat_all" -> ctx.isRepeatAll
            "@hasnext", "@has_next", "@next" -> ctx.hasNext
            "@hasprevious", "@hasprev", "@has_previous", "@prev", "@previous" -> ctx.hasPrevious
            "@landscape" -> ctx.isLandscape
            "@portrait" -> !ctx.isLandscape
            "@lyrics", "@haslyrics" -> ctx.hasLyrics
            "@nolyrics" -> !ctx.hasLyrics
            "@lossless", "@hires" -> ctx.isLossless
            "@lossy" -> !ctx.isLossless
            "@queue", "@hasqueue" -> ctx.hasQueue
            "@about", "@hasabout" -> ctx.hasAbout
            "@singing" -> ctx.isSinging
            "@seeking", "@scrubbing" -> ctx.isSeeking
            else -> false
        }

    private fun resolveSettingOrFlag(
        key: String,
        ctx: MochyConditionContext,
    ): String =
        if (key.startsWith("@")) {
            evalFlag(key, ctx).toString()
        } else {
            ctx.settings[key].orEmpty()
        }

    fun interpolate(
        template: String,
        tokens: MochyTokenValues,
    ): String {
        if ('{' !in template) return template
        var hadEmptyToken = false
        val replaced =
            TOKEN_REGEX.replace(template) { match ->
                val rawKey = match.groupValues[1]
                val resolved =
                    if (rawKey.startsWith("$")) {
                        tokens.settings[rawKey.substring(1)].orEmpty()
                    } else {
                        resolveTokenKey(rawKey.lowercase(), tokens)
                    }
                if (resolved.isBlank()) hadEmptyToken = true
                resolved
            }
        if (!hadEmptyToken) return replaced
        val cleaned =
            replaced
                .replace(DUPLICATE_SEP_REGEX, " $1 ")
                .replace(LEADING_ORPHAN_SEP_REGEX, "")
                .replace(TRAILING_ORPHAN_SEP_REGEX, "")
                .trim()
        return if (ONLY_ORPHAN_SEP_REGEX.matches(cleaned)) "" else cleaned
    }

    private fun resolveTokenKey(
        keyLower: String,
        tokens: MochyTokenValues,
    ): String =
        when (keyLower) {
            "title" -> tokens.title
            "artist" -> tokens.artist
            "album" -> tokens.album
            "elapsed", "position", "current" -> tokens.elapsed
            "remaining" -> tokens.remaining
            "length", "duration", "total" -> tokens.length
            "percent" -> tokens.percent
            "prev", "prevtitle" -> tokens.prev
            "prevartist" -> tokens.prevArtist
            "prevlength" -> tokens.prevLength
            "next", "nexttitle" -> tokens.upcomingTracks.firstOrNull()?.title?.ifBlank { tokens.next } ?: tokens.next
            "nextartist" -> tokens.upcomingTracks.firstOrNull()?.artist?.ifBlank { tokens.nextArtist } ?: tokens.nextArtist
            "nextlength" -> tokens.upcomingTracks.firstOrNull()?.length?.ifBlank { tokens.nextLength } ?: tokens.nextLength
            "queue" -> {
                val pos = tokens.queuePosition.toIntOrNull() ?: 0
                val size = tokens.queueSize.toIntOrNull() ?: 0
                if (size > 0 && pos > 0) "$pos / $size" else tokens.queueTitle
            }
            "queueposition" -> tokens.queuePosition
            "queuesize" -> tokens.queueSize
            "queueleft" -> {
                tokens.queueLeft.ifBlank {
                    val pos = tokens.queuePosition.toIntOrNull() ?: 0
                    val size = tokens.queueSize.toIntOrNull() ?: 0
                    (size - pos).coerceAtLeast(0).toString()
                }
            }
            "queuetitle", "source" -> tokens.queueTitle
            "line" -> tokens.line
            "nextline" -> tokens.nextLine
            "prevline" -> tokens.prevLine
            "translation" -> tokens.translation
            "word" -> tokens.word
            "codec" -> tokens.codec
            "kbps", "bitrate" -> tokens.kbps
            "quality" -> tokens.quality
            "device" -> tokens.device
            "volume" -> tokens.volume
            "khz", "samplerate" -> tokens.sampleRateKhz
            "bits", "bitdepth" -> tokens.bits
            "year", "released" -> tokens.year
            "genres", "genre" -> tokens.genres
            "about" -> tokens.about
            else -> {
                val nextMatch = NEXT_INDEXED_REGEX.matchEntire(keyLower)
                if (nextMatch != null) {
                    val idx = (nextMatch.groupValues[1].toIntOrNull() ?: 1) - 1
                    val field = nextMatch.groupValues[2]
                    val item =
                        tokens.upcomingTracks.getOrNull(idx)
                            ?: if (idx == 0) MochyTokenTrack(tokens.next, tokens.nextArtist, tokens.nextLength) else null
                    when (field) {
                        "artist" -> item?.artist.orEmpty()
                        "length" -> item?.length.orEmpty()
                        else -> item?.title.orEmpty()
                    }
                } else {
                    ""
                }
            }
        }

    fun containsTimeToken(template: String): Boolean {
        val lower = template.lowercase()
        return HIGH_FREQ_TIME_TOKENS.any { it in lower }
    }

    fun containsLyricsToken(template: String): Boolean {
        val lower = template.lowercase()
        return HIGH_FREQ_LYRICS_TOKENS.any { it in lower }
    }

    fun containsVolumeOrDeviceToken(template: String): Boolean {
        val lower = template.lowercase()
        return "{volume}" in lower || "{device}" in lower
    }
}
