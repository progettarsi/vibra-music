/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.analysis

import kotlin.math.max
import kotlin.math.min

/** Inclusive time interval in milliseconds where synced lyrics indicate active vocals. */
data class VocalInterval(
    val startMs: Long,
    val endMs: Long,
)

/**
 * High-precision vocal activity prior derived from synced lyrics (LRC / Enhanced LRC / TTML)
 * and optional SponsorBlock non-music skip ranges.
 */
data class VocalPrior(
    val hasSyncedLyrics: Boolean,
    val firstVocalMs: Long?,
    val lastVocalEndMs: Long?,
    val vocalIntervals: List<VocalInterval>,
    val skipRanges: List<LongRange> = emptyList(),
) {
    /** Returns `true` if [timeMs] falls inside any synced vocal interval. */
    fun isVocalAt(timeMs: Long): Boolean {
        if (vocalIntervals.isEmpty()) return false
        var lo = 0
        var hi = vocalIntervals.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val iv = vocalIntervals[mid]
            when {
                timeMs < iv.startMs -> hi = mid - 1
                timeMs > iv.endMs -> lo = mid + 1
                else -> return true
            }
        }
        return false
    }

    /**
     * Returns a soft vocal probability hint in `0f..1f` when [hasSyncedLyrics] is true,
     * or `null` when no synced lyrics are available.
     */
    fun vocalPriorProbability(timeMs: Long): Float? {
        if (!hasSyncedLyrics || vocalIntervals.isEmpty()) return null
        if (isVocalAt(timeMs)) return 0.90f
        // Smooth 300 ms taper right outside an interval so vocal breath tails aren't cut harshly.
        for (iv in vocalIntervals) {
            val dist =
                when {
                    timeMs < iv.startMs -> iv.startMs - timeMs
                    timeMs > iv.endMs -> timeMs - iv.endMs
                    else -> 0L
                }
            if (dist in 1L..300L) {
                return 0.90f * (1f - dist / 300f)
            }
        }
        return 0.08f
    }
}

/**
 * Pure-Kotlin parser turning cached `LyricsEntity.lyrics` text into a [VocalPrior].
 * Supports standard LRC (`[mm:ss.xx]`), Enhanced LRC inline word timestamps (`<mm:ss.xx>`),
 * and simple TTML `begin="…" end="…"` attributes.
 */
object LyricsVocalPrior {
    private const val LYRICS_NOT_FOUND = "LYRICS_NOT_FOUND"
    private const val DEFAULT_LINE_HOLD_MS = 4_200L
    private const val MIN_LINE_HOLD_MS = 800L
    private const val MERGE_GAP_MS = 450L

    private val LRC_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val ENHANCED_WORD_REGEX = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val TTML_LINE_REGEX = Regex("""<p[^>]*\bbegin="([^"]+)"[^>]*\bend="([^"]+)"[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
    private val XML_TAG_REGEX = Regex("""<[^>]+>""")

    fun parse(
        lyricsText: String?,
        durationMs: Long? = null,
        skipRanges: List<LongRange> = emptyList(),
    ): VocalPrior {
        if (lyricsText.isNullOrBlank() || lyricsText.trim() == LYRICS_NOT_FOUND) {
            return VocalPrior(
                hasSyncedLyrics = false,
                firstVocalMs = null,
                lastVocalEndMs = null,
                vocalIntervals = emptyList(),
                skipRanges = skipRanges,
            )
        }

        val rawIntervals =
            if (lyricsText.contains("<p") && lyricsText.contains("begin=")) {
                parseTtml(lyricsText, durationMs)
            } else {
                parseLrc(lyricsText, durationMs)
            }

        if (rawIntervals.isEmpty()) {
            return VocalPrior(
                hasSyncedLyrics = false,
                firstVocalMs = null,
                lastVocalEndMs = null,
                vocalIntervals = emptyList(),
                skipRanges = skipRanges,
            )
        }

        val merged = mergeIntervals(rawIntervals)
        return VocalPrior(
            hasSyncedLyrics = true,
            firstVocalMs = merged.first().startMs,
            lastVocalEndMs = merged.last().endMs,
            vocalIntervals = merged,
            skipRanges = skipRanges,
        )
    }

    private fun parseLrc(text: String, durationMs: Long?): List<VocalInterval> {
        data class TimedLine(val startMs: Long, val text: String, val lastWordMs: Long?)

        val timedLines = ArrayList<TimedLine>()
        for (rawLine in text.lineSequence()) {
            val matches = LRC_TAG_REGEX.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val stripped = rawLine.replace(LRC_TAG_REGEX, "").trim()
            val wordMatches = ENHANCED_WORD_REGEX.findAll(stripped).toList()
            val lastWordMs = wordMatches.lastOrNull()?.let { matchToMs(it) }
            val cleanText = stripped.replace(ENHANCED_WORD_REGEX, " ").trim()
            for (m in matches) {
                val startMs = matchToMs(m)
                timedLines.add(TimedLine(startMs, cleanText, lastWordMs))
            }
        }
        if (timedLines.isEmpty()) return emptyList()
        timedLines.sortBy { it.startMs }

        val intervals = ArrayList<VocalInterval>(timedLines.size)
        for (i in timedLines.indices) {
            val line = timedLines[i]
            if (isInstrumentalOrBlank(line.text)) continue
            if (durationMs != null && durationMs > 0L && line.startMs >= durationMs) continue
            val nextStartMs = timedLines.getOrNull(i + 1)?.startMs
            val estimatedEnd =
                when {
                    line.lastWordMs != null && line.lastWordMs > line.startMs ->
                        line.lastWordMs + 700L
                    nextStartMs != null && nextStartMs > line.startMs ->
                        min(nextStartMs, line.startMs + DEFAULT_LINE_HOLD_MS)
                    else ->
                        line.startMs + DEFAULT_LINE_HOLD_MS
                }
            val minHoldEnd = max(line.startMs + MIN_LINE_HOLD_MS, estimatedEnd)
            val finalEnd =
                if (durationMs != null && durationMs > 0L) {
                    min(minHoldEnd, durationMs)
                } else {
                    minHoldEnd
                }
            if (finalEnd > line.startMs) {
                intervals.add(VocalInterval(line.startMs, finalEnd))
            }
        }
        return intervals
    }

    private fun parseTtml(text: String, durationMs: Long?): List<VocalInterval> {
        val intervals = ArrayList<VocalInterval>()
        for (m in TTML_LINE_REGEX.findAll(text)) {
            val beginMs = parseClockTimestamp(m.groupValues[1]) ?: continue
            val rawEndMs = parseClockTimestamp(m.groupValues[2]) ?: continue
            val content = m.groupValues[3].replace(XML_TAG_REGEX, " ").trim()
            if (isInstrumentalOrBlank(content)) continue
            if (durationMs != null && durationMs > 0L && beginMs >= durationMs) continue
            val endMs =
                if (durationMs != null && durationMs > 0L) {
                    min(rawEndMs, durationMs)
                } else {
                    rawEndMs
                }
            if (endMs > beginMs) {
                intervals.add(VocalInterval(beginMs, endMs))
            }
        }
        return intervals
    }

    private fun matchToMs(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLongOrNull() ?: 0L
        val seconds = match.groupValues[2].toLongOrNull() ?: 0L
        val fracRaw = match.groupValues[3]
        val millis =
            when (fracRaw.length) {
                0 -> 0L
                1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                else -> fracRaw.take(3).toLongOrNull() ?: 0L
            }
        return minutes * 60_000L + seconds * 1_000L + millis
    }

    private fun parseClockTimestamp(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.endsWith("s")) {
            val sec = trimmed.dropLast(1).toDoubleOrNull() ?: return null
            return (sec * 1_000.0).toLong().coerceAtLeast(0L)
        }
        val parts = trimmed.split(":")
        return when (parts.size) {
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                (m * 60_000L + (s * 1_000.0).toLong()).coerceAtLeast(0L)
            }
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                (h * 3_600_000L + m * 60_000L + (s * 1_000.0).toLong()).coerceAtLeast(0L)
            }
            else -> trimmed.toDoubleOrNull()?.let { (it * 1_000.0).toLong().coerceAtLeast(0L) }
        }
    }

    private fun isInstrumentalOrBlank(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        val lower = t.lowercase()
        if (lower == "♪" || lower == "♫" || lower == "..." || lower == "…" ||
            lower == "[instrumental]" || lower == "(instrumental)" || lower == "instrumental" ||
            lower == "[music]" || lower == "(music)"
        ) {
            return true
        }
        return t.none { it.isLetterOrDigit() }
    }

    private fun mergeIntervals(intervals: List<VocalInterval>): List<VocalInterval> {
        if (intervals.isEmpty()) return emptyList()
        val sorted = intervals.sortedBy { it.startMs }
        val merged = ArrayList<VocalInterval>(sorted.size)
        var curStart = sorted[0].startMs
        var curEnd = sorted[0].endMs
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.startMs <= curEnd + MERGE_GAP_MS) {
                curEnd = max(curEnd, next.endMs)
            } else {
                merged.add(VocalInterval(curStart, curEnd))
                curStart = next.startMs
                curEnd = next.endMs
            }
        }
        merged.add(VocalInterval(curStart, curEnd))
        return merged
    }
}
