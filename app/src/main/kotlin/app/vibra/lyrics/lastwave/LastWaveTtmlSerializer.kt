/*
 * Vibra (2026) — LastWave canonical JSON to TTML/plain serializer.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics.lastwave

object LastWaveTtmlSerializer {
    private const val TTML_NS = "http://www.w3.org/ns/ttml"
    private const val TTM_NS = "http://www.w3.org/ns/ttml#metadata"
    private const val DEFAULT_FINAL_LINE_DURATION_MS = 4_000L
    private const val DEFAULT_LAST_WORD_DURATION_MS = 500L
    private const val MAX_SYNTHETIC_LAST_WORD_DURATION_MS = 2_000L

    private data class ResolvedWord(
        val text: String,
        val startMs: Long,
        val endMs: Long,
        val trailingSeparator: String = "",
    )

    private data class ResolvedLine(
        val startMs: Long,
        val endMs: Long,
        val text: String,
        val isBg: Boolean,
        val vocalist: String?,
        val romanized: String?,
        val words: List<ResolvedWord>,
    )

    fun serialize(response: LastWaveLyricsResponse): String? {
        if (response.lines.isEmpty()) return null

        val syncType = response.syncType?.trim()?.lowercase()
        val allowWordSync = syncType == "word"
        val isSynced = allowWordSync || syncType == "line"
        if (!isSynced) {
            return serializePlain(response.lines)
        }

        val timedSourceLines =
            response.lines.filter { line ->
                val start = line.start
                start != null && start >= 0L && (line.text.isNotBlank() || !line.words.isNullOrEmpty())
            }
        if (timedSourceLines.isEmpty()) {
            return serializePlain(response.lines)
        }

        val trackDurationMs = response.durationMs?.takeIf { it > 0L }
        val resolvedLines = resolveLines(timedSourceLines, trackDurationMs, allowWordSync)
        if (resolvedLines.isEmpty()) {
            return serializePlain(response.lines)
        }

        val declaredAgents =
            resolvedLines
                .mapNotNull { it.vocalist }
                .distinct()

        return buildString {
            append("<tt xmlns=\"").append(TTML_NS).append("\" xmlns:ttm=\"").append(TTM_NS).append("\">")
            if (declaredAgents.isNotEmpty()) {
                append("<head><metadata>")
                declaredAgents.forEach { agent ->
                    append("<ttm:agent xml:id=\"").append(escapeXml(agent)).append("\" type=\"person\"/>")
                }
                append("</metadata></head>")
            }
            append("<body><div>")
            resolvedLines.forEach { line ->
                append("\n<p begin=\"").append(line.startMs).append("ms\" end=\"").append(line.endMs).append("ms\"")
                if (line.vocalist != null) {
                    append(" ttm:agent=\"").append(escapeXml(line.vocalist)).append("\"")
                }
                append(">")
                if (line.isBg) {
                    append("<span ttm:role=\"x-bg\">")
                }
                if (line.words.isNotEmpty()) {
                    // Emit spans on the same line: TTMLParser trims inter-span text containing newlines.
                    line.words.forEach { word ->
                        append("<span begin=\"").append(word.startMs)
                            .append("ms\" end=\"").append(word.endMs).append("ms\">")
                            .append(escapeXml(word.text))
                            .append("</span>")
                        if (word.trailingSeparator.isNotEmpty()) {
                            append(escapeXml(word.trailingSeparator))
                        }
                    }
                } else {
                    append(escapeXml(line.text))
                }
                if (line.isBg) {
                    append("</span>")
                }
                if (!line.romanized.isNullOrBlank()) {
                    append("<span ttm:role=\"x-roman\">").append(escapeXml(line.romanized)).append("</span>")
                }
                append("</p>")
            }
            append("\n</div></body></tt>")
        }
    }

    private fun serializePlain(lines: List<LastWaveLine>): String? =
        lines
            .map { line ->
                val raw =
                    line.text.takeIf { it.isNotBlank() }
                        ?: line.words.orEmpty().joinToString(separator = "") { it.text }
                sanitizeXmlText(raw).trim()
            }.filter { it.isNotEmpty() }
            .joinToString(separator = "\n")
            .takeIf { it.isNotBlank() }

    private fun resolveLines(
        lines: List<LastWaveLine>,
        trackDurationMs: Long?,
        allowWordSync: Boolean,
    ): List<ResolvedLine> =
        lines.mapIndexedNotNull { index, line ->
            val lineStart = line.start?.takeIf { it >= 0L } ?: return@mapIndexedNotNull null
            val nextLineStart =
                lines
                    .asSequence()
                    .drop(index + 1)
                    .mapNotNull { it.start }
                    .firstOrNull { it > lineStart }

            val rawWords =
                if (allowWordSync) {
                    line.words.orEmpty().filter { it.text.isNotEmpty() && (it.start ?: -1L) >= 0L }
                } else {
                    emptyList()
                }
            val maxExplicitWordEnd = rawWords.mapNotNull { it.end }.maxOrNull()?.takeIf { it > lineStart }
            val preliminaryLineEnd =
                line.end?.takeIf { it > lineStart }
                    ?: maxExplicitWordEnd
                    ?: nextLineStart
                    ?: trackDurationMs?.takeIf { it > lineStart }
                    ?: (lineStart + DEFAULT_FINAL_LINE_DURATION_MS)

            val resolvedWords = resolveWords(rawWords, line.text, preliminaryLineEnd, nextLineStart)
            val effectiveLineEnd =
                maxOf(
                    preliminaryLineEnd,
                    resolvedWords.maxOfOrNull { it.endMs } ?: preliminaryLineEnd,
                )
            val fallbackText =
                line.text.takeIf { it.isNotBlank() }
                    ?: resolvedWords.joinToString(separator = "") { it.text + it.trailingSeparator }
            if (fallbackText.isBlank() && resolvedWords.isEmpty()) return@mapIndexedNotNull null

            val vocalist = line.vocalist?.trim()?.lowercase()?.takeIf { it == "v1" || it == "v2" }
            val romanized = line.romanized?.trim()?.takeIf { it.isNotEmpty() }

            ResolvedLine(
                startMs = lineStart,
                endMs = effectiveLineEnd,
                text = fallbackText,
                isBg = line.isBg,
                vocalist = vocalist,
                romanized = romanized,
                words = resolvedWords,
            )
        }

    private fun resolveWords(
        words: List<LastWaveWord>,
        lineText: String,
        lineEndMs: Long,
        nextLineStartMs: Long?,
    ): List<ResolvedWord> {
        if (words.isEmpty()) return emptyList()
        val separators = computeInterWordSeparators(words, lineText)
        return words.mapIndexed { index, word ->
            val startMs = word.start!!.coerceAtLeast(0L)
            val nextWordStart =
                words
                    .asSequence()
                    .drop(index + 1)
                    .mapNotNull { it.start }
                    .firstOrNull { it > startMs }
            val endMs =
                word.end?.takeIf { it > startMs }
                    ?: nextWordStart
                    ?: lineEndMs.takeIf { it > startMs }
                    ?: nextLineStartMs
                        ?.takeIf { it > startMs }
                        ?.coerceAtMost(startMs + MAX_SYNTHETIC_LAST_WORD_DURATION_MS)
                    ?: (startMs + DEFAULT_LAST_WORD_DURATION_MS)
            ResolvedWord(
                text = word.text,
                startMs = startMs,
                endMs = endMs,
                trailingSeparator = separators[index],
            )
        }
    }

    /**
     * LastWave typically embeds leading or trailing spaces inside `words[].text` so
     * `words.joinToString("") == lineText`. When that holds (including CJK or hyphenated
     * syllables), emit no extra separators. Only when `words` lack spaces that exist in
     * `lineText`, recover the exact whitespace segments from `lineText`.
     */
    private fun computeInterWordSeparators(
        words: List<LastWaveWord>,
        lineText: String,
    ): List<String> {
        val empty = List(words.size) { "" }
        if (words.size <= 1 || lineText.isBlank()) return empty

        val concatenated = words.joinToString(separator = "") { it.text }
        if (concatenated == lineText) return empty

        val recovered = MutableList(words.size) { "" }
        var cursor = 0
        for (i in words.indices) {
            val token = words[i].text
            val matchIndex = lineText.indexOf(token, startIndex = cursor)
            if (matchIndex < 0) return empty
            if (i > 0) {
                val between = lineText.substring(cursor, matchIndex)
                if (between.isNotEmpty() && between.all { it.isWhitespace() }) {
                    recovered[i - 1] = between
                } else if (between.isNotEmpty()) {
                    return empty
                }
            }
            cursor = matchIndex + token.length
        }
        return recovered
    }

    private fun sanitizeXmlText(value: String): String =
        buildString(value.length) {
            for (ch in value) {
                val code = ch.code
                val validXmlChar =
                    code == 0x9 ||
                        code == 0xA ||
                        code == 0xD ||
                        (code in 0x20..0xD7FF) ||
                        (code in 0xE000..0xFFFD)
                if (validXmlChar) append(ch)
            }
        }

    private fun escapeXml(value: String): String {
        val clean = sanitizeXmlText(value)
        return buildString(clean.length) {
            for (ch in clean) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(ch)
                }
            }
        }
    }
}
