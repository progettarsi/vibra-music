/*
 * Vibra (2026) — pure YouTube / YouTube Music URL parser for direct Search submit routing.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Direct navigation or playback target parsed from a URL pasted into Search. */
sealed interface SearchUrlTarget {
    data class Video(
        val videoId: String,
        val playlistId: String? = null,
    ) : SearchUrlTarget

    data class Playlist(
        val playlistId: String,
    ) : SearchUrlTarget

    data class Browse(
        val browseId: String,
    ) : SearchUrlTarget

    data class Channel(
        val channelId: String,
    ) : SearchUrlTarget
}

private val YouTubeHosts =
    setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
    )

private val ShortYouTubeHosts =
    setOf(
        "youtu.be",
        "www.youtu.be",
    )

private val SafeIdRegex = Regex("^[A-Za-z0-9_-]{2,128}$")
private val VideoIdRegex = Regex("^[A-Za-z0-9_-]{6,32}$")

/**
 * Parses a pasted YouTube or YouTube Music URL into a direct [SearchUrlTarget], or returns `null`
 * so ordinary queries and unsupported URLs fall through cleanly to standard text search.
 */
fun parseSearchUrl(raw: String): SearchUrlTarget? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null

    val candidate =
        when {
            trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed

            else -> {
                val lower = trimmed.lowercase(Locale.ROOT)
                val matchedBareHost =
                    (YouTubeHosts + ShortYouTubeHosts).any { host ->
                        lower.startsWith("$host/")
                    }
                if (matchedBareHost) "https://$trimmed" else return null
            }
        }

    val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val isShortHost = host in ShortYouTubeHosts
    if (!isShortHost && host !in YouTubeHosts) return null

    val segments =
        uri.rawPath
            .orEmpty()
            .split('/')
            .filter { it.isNotBlank() }
            .map(::decodeUrlComponent)
    val queryParams = parseQueryParams(uri.rawQuery)

    if (isShortHost) {
        val videoId = segments.firstOrNull()?.takeIf { VideoIdRegex.matches(it) } ?: return null
        val playlistId = queryParams["list"]?.let(::normalizePlaylistId)
        return SearchUrlTarget.Video(videoId = videoId, playlistId = playlistId)
    }

    val first = segments.firstOrNull()?.lowercase(Locale.ROOT) ?: return null
    return when (first) {
        "watch" -> {
            val videoId = queryParams["v"]?.takeIf { VideoIdRegex.matches(it) }
            val playlistId = queryParams["list"]?.let(::normalizePlaylistId)
            when {
                videoId != null -> SearchUrlTarget.Video(videoId = videoId, playlistId = playlistId)
                playlistId != null -> SearchUrlTarget.Playlist(playlistId = playlistId)
                else -> null
            }
        }

        "shorts", "live", "embed", "v" -> {
            val videoId = segments.getOrNull(1)?.takeIf { VideoIdRegex.matches(it) } ?: return null
            val playlistId = queryParams["list"]?.let(::normalizePlaylistId)
            SearchUrlTarget.Video(videoId = videoId, playlistId = playlistId)
        }

        "playlist" -> {
            val playlistId = queryParams["list"]?.let(::normalizePlaylistId) ?: return null
            SearchUrlTarget.Playlist(playlistId = playlistId)
        }

        "browse" -> {
            val browseId = segments.getOrNull(1)?.takeIf { SafeIdRegex.matches(it) } ?: return null
            SearchUrlTarget.Browse(browseId = browseId)
        }

        "channel" -> {
            val channelId = segments.getOrNull(1)?.takeIf { SafeIdRegex.matches(it) } ?: return null
            SearchUrlTarget.Channel(channelId = channelId)
        }

        else -> null
    }
}

private fun normalizePlaylistId(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val normalized =
        if (trimmed.startsWith("VL") && trimmed.length > 2) {
            trimmed.removePrefix("VL")
        } else {
            trimmed
        }
    return normalized.takeIf { SafeIdRegex.matches(it) }
}

private fun parseQueryParams(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (pair in rawQuery.split('&')) {
        if (pair.isEmpty()) continue
        val eqIdx = pair.indexOf('=')
        val key = decodeUrlComponent(if (eqIdx >= 0) pair.substring(0, eqIdx) else pair)
        if (key.isEmpty() || result.containsKey(key)) continue
        val value = if (eqIdx >= 0) decodeUrlComponent(pair.substring(eqIdx + 1)) else ""
        if (value.isNotBlank()) {
            result[key] = value
        }
    }
    return result
}

private fun decodeUrlComponent(raw: String): String =
    runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
