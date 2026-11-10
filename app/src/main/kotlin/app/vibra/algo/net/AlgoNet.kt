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

// ── MusicBrainz recordings ─────────────────────────────────────────────────────────

internal fun musicBrainzRecordingUrl(title: String, artist: String): String {
    fun quoted(value: String) = "\"" + value.replace("\"", "") + "\""
    val query = "recording:" + quoted(plainTitle(title)) + if (artist.isBlank()) "" else " AND artist:" + quoted(artist)
    return "https://musicbrainz.org/ws/2/recording?query=${encode(query)}&fmt=json&limit=1"
}

private val recordingId = Regex("\"id\":\"([0-9a-f]{8}-[0-9a-f-]{27})\"")
private val recordingScore = Regex("\"score\":(\\d+)")
private val recordingLength = Regex("\"length\":(\\d+)")

/**
 * Id of the first recording of a search. The answer lists every release of the recording and can
 * be hundreds of kilobytes long, so only its start is downloaded: the id, the match score and the
 * length come first, and that is all this needs.
 */
internal fun parseMusicBrainzRecording(text: String?, durationSec: Int, minScore: Int = 90): String? {
    val body = text ?: return null
    val start = body.indexOf("\"recordings\":[")
    if (start < 0) return null
    val head = body.substring(start, minOf(body.length, start + 1_500))
    val id = recordingId.find(head)?.groupValues?.get(1) ?: return null
    val score = recordingScore.find(head)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    if (score < minScore) return null
    val length = recordingLength.find(head)?.groupValues?.get(1)?.toLongOrNull()
    // The same title can be a live take or an edit; a different length means a different recording.
    if (durationSec > 0 && length != null && kotlin.math.abs(length / 1000 - durationSec) > 8) return null
    return id
}

// ── AcousticBrainz ─────────────────────────────────────────────────────────────────

/** What AcousticBrainz measured in a recording's audio. Probabilities are 0..1. */
internal data class Acoustic(
    val bpm: Double? = null,
    val loudness: Double? = null,
    val moods: Map<String, Double> = emptyMap(),
)

internal fun acousticBrainzLowUrl(mbids: List<String>) =
    "https://acousticbrainz.org/api/v1/low-level?recording_ids=${mbids.joinToString(";")}" +
        "&features=rhythm.bpm;lowlevel.average_loudness"

internal fun acousticBrainzHighUrl(mbids: List<String>) =
    "https://acousticbrainz.org/api/v1/high-level?recording_ids=${mbids.joinToString(";")}"

private fun JsonObject.first(mbid: String): JsonObject? = ((this[mbid] as? JsonObject)?.get("0")) as? JsonObject

/** Tempo and loudness by recording id; a recording AcousticBrainz never analysed is simply absent. */
internal fun parseAcousticLow(text: String?): Map<String, Acoustic> {
    val root = parse(text) as? JsonObject ?: return emptyMap()
    return root.keys.mapNotNull { mbid ->
        val entry = root.first(mbid) ?: return@mapNotNull null
        val bpm = (entry["rhythm"] as? JsonObject)?.get("bpm")?.jsonPrimitive?.doubleOrNull?.takeIf { it in 40.0..240.0 }
        val loudness = (entry["lowlevel"] as? JsonObject)?.get("average_loudness")?.jsonPrimitive?.doubleOrNull
        mbid to Acoustic(bpm = bpm, loudness = loudness)
    }.toMap()
}

// Classifier name to the label whose probability is wanted.
private val acousticMoods =
    mapOf(
        "mood_happy" to "happy",
        "mood_sad" to "sad",
        "mood_relaxed" to "relaxed",
        "mood_aggressive" to "aggressive",
        "mood_party" to "party",
        "mood_acoustic" to "acoustic",
        "mood_electronic" to "electronic",
        "danceability" to "danceable",
    )

/** Mood probabilities by recording id. */
internal fun parseAcousticHigh(text: String?): Map<String, Acoustic> {
    val root = parse(text) as? JsonObject ?: return emptyMap()
    return root.keys.mapNotNull { mbid ->
        val high = root.first(mbid)?.get("highlevel") as? JsonObject ?: return@mapNotNull null
        val moods =
            acousticMoods.mapNotNull { (classifier, label) ->
                val all = (high[classifier] as? JsonObject)?.get("all") as? JsonObject
                all?.get(label)?.jsonPrimitive?.doubleOrNull?.let { label to it.coerceIn(0.0, 1.0) }
            }.toMap()
        if (moods.isEmpty()) null else mbid to Acoustic(moods = moods)
    }.toMap()
}
