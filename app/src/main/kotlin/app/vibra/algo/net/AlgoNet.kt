/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.net

import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import moe.rukamori.archivetune.BuildConfig
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

// Public music-data services the engine may ask about a song or an artist. They receive a title or
// an artist name and nothing else: no account, no token, no listening history.

/** GET returning at most [maxBytes] of the body, or null on any failure. */
internal fun interface AlgoHttp {
    suspend fun get(url: String, maxBytes: Long): String?
}

internal object OkHttpAlgoHttp : AlgoHttp {
    // MusicBrainz asks every client to name itself with a way to reach its maintainers.
    private val userAgent = "vibra/${BuildConfig.VERSION_NAME} ( https://github.com/progettarsi/vibra-music )"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun get(url: String, maxBytes: Long): String? =
        try {
            val request = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) return null
                // Some answers are megabytes long and only their start is needed: read that much and hang up.
                val source = response.body.source()
                source.request(maxBytes)
                val size = minOf(source.buffer.size, maxBytes)
                source.buffer.readUtf8(size)
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }

    private suspend fun Call.await(): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (!continuation.isActive) response.close()
                        else continuation.resume(response) { _, value, _ -> value.close() }
                    }
                },
            )
        }
}

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

private fun parse(text: String?): JsonElement? = text?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }

private fun JsonObject.text(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content

internal fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

/** Strips what YouTube adds to titles and other services do not have: "(Official Video)", "feat. X", "- Remastered". */
internal fun plainTitle(title: String): String =
    title
        .replace(Regex("\\s*[\\(\\[][^\\)\\]]*(official|video|audio|lyric|visuali[sz]er|remaster|live|feat\\.?|ft\\.?|prod\\.?)[^\\)\\]]*[\\)\\]]", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+(feat\\.?|ft\\.?)\\s+.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+-\\s+(remaster(ed)?|single version|radio edit).*$", RegexOption.IGNORE_CASE), "")
        .trim()
        .ifEmpty { title.trim() }

// ── MusicBrainz ────────────────────────────────────────────────────────────────────

internal data class MbArtist(val mbid: String, val name: String, val score: Int, val tags: List<Pair<String, Int>>)

internal fun musicBrainzArtistUrl(name: String) =
    "https://musicbrainz.org/ws/2/artist?query=${encode("artist:\"${name.replace("\"", "")}\"")}&fmt=json&limit=1"

/** First artist of a search, when the match is close enough to trust. */
internal fun parseMusicBrainzArtist(text: String?, minScore: Int = 90): MbArtist? {
    val artist = (parse(text) as? JsonObject)?.get("artists")?.let { it as? JsonArray }?.firstOrNull() as? JsonObject ?: return null
    val mbid = artist.text("id") ?: return null
    val score = artist["score"]?.jsonPrimitive?.intOrNull ?: 0
    if (score < minScore) return null
    val tags =
        (artist["tags"] as? JsonArray).orEmpty().mapNotNull { element ->
            val tag = element as? JsonObject ?: return@mapNotNull null
            val name = tag.text("name") ?: return@mapNotNull null
            name to (tag["count"]?.jsonPrimitive?.intOrNull ?: 0)
        }
    return MbArtist(mbid, artist.text("name").orEmpty(), score, tags)
}

// ── ListenBrainz ───────────────────────────────────────────────────────────────────

internal data class LbArtist(val mbid: String, val name: String)

internal data class LbRecording(val title: String, val artist: String)

internal fun listenBrainzSimilarArtistsUrl(mbid: String) =
    "https://labs.api.listenbrainz.org/similar-artists/json?artist_mbids=$mbid" +
        "&algorithm=session_based_days_7500_session_300_contribution_5_threshold_10_limit_100_filter_True_skip_30"

internal fun listenBrainzTopRecordingsUrl(mbid: String) =
    "https://api.listenbrainz.org/1/popularity/top-recordings-for-artist/$mbid"

internal fun parseSimilarArtists(text: String?, limit: Int = 20): List<LbArtist> =
    firstObjects(text.orEmpty(), limit).mapNotNull { element ->
        val artist = parse(element) as? JsonObject ?: return@mapNotNull null
        LbArtist(artist.text("artist_mbid") ?: return@mapNotNull null, artist.text("name") ?: return@mapNotNull null)
    }

internal fun parseTopRecordings(text: String?, limit: Int = 5): List<LbRecording> =
    firstObjects(text.orEmpty(), limit).mapNotNull { element ->
        val recording = parse(element) as? JsonObject ?: return@mapNotNull null
        LbRecording(
            recording.text("recording_name") ?: return@mapNotNull null,
            recording.text("artist_name") ?: return@mapNotNull null,
        )
    }

/**
 * The first [limit] complete objects of a JSON array, from text that may stop mid-way: the
 * answers this is used on are cut short on purpose to save data.
 */
internal fun firstObjects(text: String, limit: Int): List<String> {
    val out = ArrayList<String>(limit)
    var depth = 0
    var start = -1
    var inString = false
    var escaped = false
    for (index in text.indices) {
        val char = text[index]
        if (inString) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> inString = false
            }
            continue
        }
        when (char) {
            '"' -> inString = true
            '{' -> {
                if (depth == 0) start = index
                depth++
            }
            '}' -> {
                depth--
                if (depth == 0 && start >= 0) {
                    out += text.substring(start, index + 1)
                    start = -1
                    if (out.size >= limit) return out
                }
            }
        }
    }
    return out
}

// ── Deezer ─────────────────────────────────────────────────────────────────────────

internal data class DeezerTrack(val bpm: Double?, val gain: Double?)

internal fun deezerSearchUrl(title: String, artist: String) =
    "https://api.deezer.com/search?q=${encode("$artist ${plainTitle(title)}".trim())}&limit=3"

internal fun deezerTrackUrl(id: Long) = "https://api.deezer.com/track/$id"

/** Id of the first result whose artist and length agree with the song that was asked about. */
internal fun parseDeezerSearch(text: String?, artist: String, durationSec: Int): Long? {
    val data = (parse(text) as? JsonObject)?.get("data") as? JsonArray ?: return null
    val wanted = artist.trim().lowercase()
    return data.firstNotNullOfOrNull { element ->
        val track = element as? JsonObject ?: return@firstNotNullOfOrNull null
        val name = (track["artist"] as? JsonObject)?.text("name")?.lowercase().orEmpty()
        val length = track["duration"]?.jsonPrimitive?.intOrNull ?: 0
        val sameArtist = wanted.isEmpty() || name.contains(wanted) || wanted.contains(name)
        val sameLength = durationSec <= 0 || length <= 0 || kotlin.math.abs(length - durationSec) <= 8
        if (sameArtist && sameLength) track["id"]?.jsonPrimitive?.longOrNull else null
    }
}

/** Deezer answers 0 when it has no tempo for a track; that is "unknown", not "zero". */
internal fun parseDeezerTrack(text: String?): DeezerTrack? {
    val track = parse(text) as? JsonObject ?: return null
    if (track["id"] == null) return null
    return DeezerTrack(
        bpm = track["bpm"]?.jsonPrimitive?.doubleOrNull?.takeIf { it in 40.0..240.0 },
        gain = track["gain"]?.jsonPrimitive?.doubleOrNull,
    )
}
