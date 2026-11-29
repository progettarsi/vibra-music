/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * Apple Music artist header lookup (iTunes Search + catalogue title proof + music.apple.com
 * serialized-server-data hydration) follows BitChord's AppleArtistArt.kt & AppleCatalogue.kt
 * (github.com/kushagrasinghx/BitChord, GPL-3.0).
 */

package app.vibra.canvas

import androidx.compose.runtime.Immutable
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Apple Music artist header assets: a high-res portrait photograph, optional transparent title
 * logo PNG, and optional looping HLS motion portrait (`motionArtistSquare1x1`).
 */
@Immutable
data class AppleArtistArt(
    val appleArtistId: Long,
    val heroUrl: String,
    val logoUrl: String?,
    val logoAspect: Float,
    val videoUrl: String?,
    val background: Int?,
    val accent: Int?,
)

/**
 * Pure Kotlin matching and HTML/JSON parsing for [AppleArtistArtRepository].
 */
object AppleArtistArtParser {
    private const val HERO_WIDTH = 1200
    private const val LOGO_WIDTH = 1000
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Case, accents and punctuation do not distinguish two artist names; `$` folds to `s`
     * (e.g. `KR$NA` == `Krsna`, `Ke$ha` == `Kesha`).
     */
    fun matchKey(name: String): String =
        Normalizer.normalize(name.lowercase(Locale.ROOT).replace('$', 's'), Normalizer.Form.NFD)
            .filter { it.isLetterOrDigit() }

    /**
     * Reduces a track or release title to what both YouTube Music and Apple Music agree on.
     * Drops titles shorter than 4 alphanumeric chars (`"War"`, `"Intro"`) to prevent weak matches.
     */
    fun titleKey(title: String): String? =
        matchKey(
            title.substringBefore(" (")
                .substringBefore(" [")
                .removeSuffix(" - Single")
                .removeSuffix(" - EP"),
        ).takeIf { it.length >= 4 }

    fun titleKeys(titles: Collection<String>): Set<String> =
        titles.mapNotNullTo(HashSet(), ::titleKey)

    /** Parses iTunes Search artist candidates whose normalized name matches [expectedKey]. */
    fun parseSearchCandidates(
        body: String,
        expectedKey: String,
    ): List<Pair<Long, String>> {
        val results =
            runCatching { json.parseToJsonElement(body).jsonObject["results"]?.jsonArray }
                .getOrNull() ?: return emptyList()
        return buildList {
            for (element in results) {
                val obj = element as? JsonObject ?: continue
                val artistName = obj.str("artistName") ?: continue
                if (matchKey(artistName) != expectedKey) continue
                val id = obj["artistId"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L } ?: continue
                val pageUrl =
                    obj.str("artistLinkUrl")
                        ?.substringBefore('?')
                        ?.takeIf { it.startsWith("https://music.apple.com/") }
                        ?: "https://music.apple.com/us/artist/$id"
                add(id to pageUrl)
            }
        }
    }

    /** Returns `true` when iTunes song lookup JSON shares at least one title key with [expectedKeys]. */
    fun lookupSharesTitles(
        body: String,
        expectedKeys: Set<String>,
    ): Boolean {
        if (expectedKeys.isEmpty()) return false
        val results =
            runCatching { json.parseToJsonElement(body).jsonObject["results"]?.jsonArray }
                .getOrNull() ?: return false
        return results.any { element ->
            val obj = element as? JsonObject ?: return@any false
            val trackMatch = obj.str("trackName")?.let(::titleKey)?.let { it in expectedKeys } == true
            val albumMatch = obj.str("collectionName")?.let(::titleKey)?.let { it in expectedKeys } == true
            trackMatch || albumMatch
        }
    }

    /**
     * Extracts [AppleArtistArt] from the `<script id="serialized-server-data">` hydration payload
     * embedded in a public `music.apple.com` artist page.
     */
    fun parseArtistPageHtml(
        appleArtistId: Long,
        html: String,
    ): AppleArtistArt? {
        val marker = html.indexOf("id=\"serialized-server-data\"")
        if (marker < 0) return null
        val start = html.indexOf('>', marker) + 1
        val end = html.indexOf("</script>", start)
        if (start <= 0 || end <= start) return null

        val root = runCatching { json.parseToJsonElement(html.substring(start, end)) }.getOrNull() ?: return null
        val header = findHeader(root) ?: return null

        val logo = (header["artistLogo"] as? JsonObject)?.get("dictionary") as? JsonObject
        val hero =
            ((header["artwork"] as? JsonObject) ?: (header["colorBackdropArtwork"] as? JsonObject))
                ?.get("dictionary") as? JsonObject ?: return null

        val heroW = hero.int("width")?.takeIf { it > 0 } ?: return null
        val heroH = hero.int("height")?.takeIf { it > 0 } ?: return null
        val heroUrl =
            hero.str("url")?.fillTemplate(
                width = HERO_WIDTH,
                height = (HERO_WIDTH.toLong() * heroH / heroW).toInt().coerceAtLeast(1),
                format = "jpg",
            ) ?: return null

        val logoW = logo?.int("width") ?: 0
        val logoH = logo?.int("height") ?: 0
        val logoUrl =
            if (logo != null && logoW > 0 && logoH > 0) {
                logo.str("url")?.fillTemplate(
                    width = LOGO_WIDTH,
                    height = (LOGO_WIDTH.toLong() * logoH / logoW).toInt().coerceAtLeast(1),
                    format = "png",
                )
            } else {
                null
            }

        val videoDict = (header["videoArtwork"] as? JsonObject)?.get("dictionary") as? JsonObject
        val clip =
            (videoDict?.get("motionArtistSquare1x1") as? JsonObject)
                ?: (videoDict?.get("motionArtistWide16x9") as? JsonObject)
        val rawVideoUrl = clip?.str("video")?.takeIf { CanvasUrls.isAcceptable(it) }

        val colourSource = (clip?.get("previewFrame") as? JsonObject)?.takeIf { rawVideoUrl != null } ?: hero
        val background = colourSource.str("bgColor")?.toArgb() ?: hero.str("bgColor")?.toArgb()
        val accent = colourSource.str("textColor1")?.toArgb() ?: background

        return AppleArtistArt(
            appleArtistId = appleArtistId,
            heroUrl = heroUrl,
            logoUrl = logoUrl,
            logoAspect = if (logoUrl != null && logoH > 0) logoW.toFloat() / logoH else 1f,
            videoUrl = rawVideoUrl,
            background = background,
            accent = accent,
        )
    }

    private fun findHeader(node: JsonElement): JsonObject? =
        when (node) {
            is JsonObject -> {
                if ("artistLogo" in node) return node
                for (value in node.values) {
                    findHeader(value)?.let { return it }
                }
                null
            }

            is JsonArray -> {
                for (item in node) {
                    findHeader(item)?.let { return it }
                }
                null
            }

            else -> null
        }

    private fun String.fillTemplate(
        width: Int,
        height: Int,
        format: String,
    ): String? {
        if (isBlank() || !contains("{w}")) return null
        return replace("{w}", width.toString())
            .replace("{h}", height.toString())
            .replace("{c}", "bb")
            .replace("{f}", format)
    }

    private fun String.toArgb(): Int? =
        takeIf { it.length == 6 }?.toIntOrNull(16)?.let { 0xFF000000.toInt() or it }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
}

/**
 * Unauthenticated Apple Music artist hero portrait & looping motion video lookup, verified against
 * the YouTube Music artist's own songs/releases so homonyms never cross-contaminate.
 */
class AppleArtistArtRepository(
    private val http: CanvasHttp = OkHttpCanvasHttp,
) {
    private class Entry(val art: AppleArtistArt?)

    private val cache =
        object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
                size > CACHE_SIZE
        }

    fun cached(browseId: String): AppleArtistArt? =
        synchronized(cache) { cache[browseId] }?.art

    fun hasSettled(browseId: String): Boolean =
        synchronized(cache) { browseId in cache }

    suspend fun artFor(
        browseId: String,
        artistName: String,
        catalogueTitles: Collection<String>,
    ): AppleArtistArt? {
        val key = AppleArtistArtParser.matchKey(artistName)
        if (key.isEmpty()) return null
        synchronized(cache) { cache[browseId] }?.let { return it.art }

        val expectedKeys = AppleArtistArtParser.titleKeys(catalogueTitles)
        if (expectedKeys.isEmpty()) return null

        val settled =
            withContext(Dispatchers.IO) {
                try {
                    lookup(artistName, key, expectedKeys)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            } ?: return null

        synchronized(cache) { cache[browseId] = settled }
        return settled.art
    }

    private suspend fun lookup(
        artistName: String,
        expectedKey: String,
        expectedTitles: Set<String>,
    ): Entry? {
        val encoded = URLEncoder.encode(artistName, "UTF-8")
        val searchResp =
            http.get(
                url = "https://itunes.apple.com/search?term=$encoded&entity=musicArtist&limit=5",
                headers = BROWSER_HEADERS,
            )
        if (!searchResp.isSuccessful) return null
        val searchBody = searchResp.body ?: return null

        val candidates = AppleArtistArtParser.parseSearchCandidates(searchBody, expectedKey)
        var verified: Pair<Long, String>? = null
        for ((artistId, pageUrl) in candidates) {
            val lookupResp =
                http.get(
                    url = "https://itunes.apple.com/lookup?id=$artistId&entity=song&limit=200",
                    headers = BROWSER_HEADERS,
                )
            if (!lookupResp.isSuccessful) continue
            val lookupBody = lookupResp.body ?: continue
            if (AppleArtistArtParser.lookupSharesTitles(lookupBody, expectedTitles)) {
                verified = artistId to pageUrl
                break
            }
        }
        val (appleArtistId, pageUrl) = verified ?: return Entry(null)

        val pageResp = http.get(pageUrl, headers = BROWSER_HEADERS)
        if (!pageResp.isSuccessful) return null
        val html = pageResp.body ?: return null
        return Entry(AppleArtistArtParser.parseArtistPageHtml(appleArtistId, html))
    }

    companion object {
        private const val CACHE_SIZE = 64
        private val BROWSER_HEADERS = mapOf("User-Agent" to CanvasConfig.USER_AGENT)

        val shared: AppleArtistArtRepository by lazy { AppleArtistArtRepository() }
    }
}
