/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.builtin

import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.core.SharedCalls
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.SecretGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class JioSaavnQuality(val targetBitrateKbps: Int) {
    HIGH(320),
    MEDIUM(160),
    LOW(96),
}

data class JioSaavnTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val artworkUrl: String? = null,
    val encryptedMediaUrl: String? = null,
    val has320Kbps: Boolean = false,
)

/**
 * Sandboxed HTTP client and strict JSON parser for JioSaavn's web API (`api.php`).
 */
class JioSaavnClient(
    baseHttpClient: OkHttpClient,
    private val moduleId: String = JioSaavnModule.MODULE_ID,
) {
    sealed interface EndpointConfig {
        data class Valid(val url: HttpUrl, val isCustom: Boolean) : EndpointConfig
        data class Invalid(val reason: String) : EndpointConfig
    }

    private val sandboxClient: OkHttpClient = ModuleUrlGuard.buildSandboxedClient(baseHttpClient)
        .newBuilder()
        .callTimeout(CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .build()

    private val strictJson = Json {
        isLenient = false
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val searchCalls = SharedCalls<List<JioSaavnTrack>>(SEARCH_TTL_MS, scope)
    private val detailCalls = SharedCalls<JioSaavnTrack?>(DETAIL_TTL_MS, scope)

    @Volatile
    private var endpointConfig: EndpointConfig = EndpointConfig.Valid(DEFAULT_ENDPOINT_URL, isCustom = false)

    fun currentEndpoint(): EndpointConfig = endpointConfig

    /**
     * Updates the optional custom API endpoint. Non-blank invalid/unsafe values fail closed
     * instead of silently falling back to `jiosaavn.com`.
     * Returns `true` if the effective configuration changed.
     */
    @Synchronized
    fun updateCustomEndpoint(raw: String): Boolean {
        val next = parseEndpointConfig(raw)
        if (next == endpointConfig) return false
        endpointConfig = next
        searchCalls.clear()
        detailCalls.clear()
        return true
    }

    suspend fun searchSongs(query: String, limit: Int): Result<List<JioSaavnTrack>> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return Result.success(emptyList())
        val validEndpoint = when (val cfg = endpointConfig) {
            is EndpointConfig.Valid -> cfg.url
            is EndpointConfig.Invalid -> return Result.failure(IOException(cfg.reason))
        }
        val cappedLimit = limit.coerceIn(1, MAX_SEARCH_LIMIT)
        val cacheKey = keyOf(validEndpoint.toString(), trimmedQuery, cappedLimit.toString())

        return searchCalls.get(cacheKey) {
            val requestUrl = validEndpoint.newBuilder()
                .setQueryParameter("__call", "search.getResults")
                .setQueryParameter("_format", "json")
                .setQueryParameter("_marker", "0")
                .setQueryParameter("api_version", "4")
                .setQueryParameter("ctx", "web6dot0")
                .setQueryParameter("p", "1")
                .setQueryParameter("n", cappedLimit.toString())
                .setQueryParameter("q", trimmedQuery)
                .build()
                .toString()

            val body = fetchJsonText(requestUrl)
            parseSearchResponse(body).getOrThrow()
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun getSongById(trackId: String): Result<JioSaavnTrack?> {
        val trimmedId = trackId.trim()
        if (trimmedId.isEmpty()) return Result.success(null)
        val validEndpoint = when (val cfg = endpointConfig) {
            is EndpointConfig.Valid -> cfg.url
            is EndpointConfig.Invalid -> return Result.failure(IOException(cfg.reason))
        }
        val cacheKey = keyOf(validEndpoint.toString(), trimmedId)

        return detailCalls.get(cacheKey) {
            val requestUrl = validEndpoint.newBuilder()
                .setQueryParameter("__call", "song.getDetails")
                .setQueryParameter("_format", "json")
                .setQueryParameter("_marker", "0")
                .setQueryParameter("api_version", "4")
                .setQueryParameter("ctx", "web6dot0")
                .setQueryParameter("pids", trimmedId)
                .build()
                .toString()

            val body = fetchJsonText(requestUrl)
            parseSongDetailsResponse(body, trimmedId).getOrThrow()
        }.onFailure { if (it is CancellationException) throw it }
    }

    fun buildStream(
        track: JioSaavnTrack,
        quality: JioSaavnQuality,
        matchedTitle: String,
        matchedArtist: String,
        matchedDurationMs: Long?,
        confidence: Float,
    ): ExternalAudioStream? {
        val encrypted = track.encryptedMediaUrl?.takeIf { it.isNotBlank() } ?: return null
        val decrypted = JioSaavnCrypto.decryptMediaUrl(encrypted) ?: return null
        // Never serve 30-second preview clips as full tracks; let the router fall back cleanly.
        if (JioSaavnCrypto.isPreviewHost(decrypted)) return null
        val requestedBitrate = when (quality) {
            JioSaavnQuality.HIGH -> if (track.has320Kbps) 320 else 160
            JioSaavnQuality.MEDIUM -> 160
            JioSaavnQuality.LOW -> 96
        }
        val streamUrl = JioSaavnCrypto.applyBitrate(decrypted, requestedBitrate)
        if (!ModuleUrlGuard.isSafeRemoteUrl(streamUrl) || SecretGuard.containsSecret(streamUrl)) {
            return null
        }
        val actualBitrate = JioSaavnCrypto.extractBitrateKbps(streamUrl) ?: requestedBitrate

        return ExternalAudioStream(
            url = streamUrl,
            format = ExternalStreamFormat.PROGRESSIVE,
            sourceId = moduleId,
            sourceLabel = "JioSaavn",
            qualityLabel = "AAC $actualBitrate kbps",
            codec = "AAC",
            bitrateKbps = actualBitrate,
            isDolbyAtmos = false,
            allowsDownload = true,
            requiresLosslessOutput = false,
            matchedTitle = matchedTitle,
            matchedArtist = matchedArtist,
            matchedDurationMs = matchedDurationMs,
            confidence = confidence,
        )
    }

    fun close() {
        searchCalls.clear()
        detailCalls.clear()
        scope.cancel()
    }

    private suspend fun fetchJsonText(url: String): String = withContext(Dispatchers.IO) {
        val response = ModuleUrlGuard.executeSandboxed(
            client = sandboxClient,
            moduleId = moduleId,
            url = url,
            headers = mapOf(
                "Accept" to "application/json",
                "User-Agent" to USER_AGENT,
            ),
            maxBytes = MAX_RESPONSE_BYTES,
        )
        if (!response.isSuccessful) {
            Timber.tag(TAG).w("JioSaavn HTTP %d from %s", response.code, ModuleUrlGuard.redactUrl(url))
            throw IOException("HTTP ${response.code}")
        }
        response.text
    }

    internal fun parseSearchResponse(body: String): Result<List<JioSaavnTrack>> = runCatching {
        val root = parseStrictContainer(body)
        val rows: List<JsonObject> = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> {
                val resultsElem = root["results"]
                when (resultsElem) {
                    is JsonArray -> resultsElem.mapNotNull { it as? JsonObject }
                    is JsonObject -> resultsElem.values.mapNotNull { it as? JsonObject }
                    null, is JsonNull -> emptyList()
                    is JsonPrimitive -> {
                        // PHP api.php occasionally returns `"results": false` for empty sets.
                        if (resultsElem.content.equals("false", ignoreCase = true)) {
                            emptyList()
                        } else {
                            throw IOException("Unexpected JioSaavn search payload")
                        }
                    }
                }
            }
            else -> throw IOException("Unexpected JioSaavn response root")
        }
        rows.mapNotNull(::parseTrackObject)
    }

    internal fun parseSongDetailsResponse(body: String, requestedId: String): Result<JioSaavnTrack?> = runCatching {
        val root = parseStrictContainer(body)
        val songObj: JsonObject? = when (root) {
            is JsonArray -> root.firstOrNull { it is JsonObject } as? JsonObject
            is JsonObject -> {
                val songsElem = root["songs"]
                when (songsElem) {
                    is JsonArray -> {
                        songsElem.mapNotNull { it as? JsonObject }
                            .firstOrNull { it.stringValue("id") == requestedId }
                            ?: songsElem.firstOrNull { it is JsonObject } as? JsonObject
                    }
                    is JsonObject -> (songsElem[requestedId] as? JsonObject)
                        ?: songsElem.values.firstOrNull { it is JsonObject } as? JsonObject
                    else -> {
                        (root[requestedId] as? JsonObject)
                            ?: if (root.containsKey("id") || root.containsKey("song") || root.containsKey("title")) {
                                root
                            } else {
                                root.entries
                                    .firstOrNull { (k, v) -> k != "modules" && v is JsonObject && looksLikeTrack(v) }
                                    ?.value as? JsonObject
                            }
                    }
                }
            }
            else -> throw IOException("Unexpected JioSaavn song details root")
        }
        songObj?.let(::parseTrackObject)
    }

    private fun parseStrictContainer(body: String): JsonElement {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) throw IOException("Empty JioSaavn response")
        val first = trimmed.first()
        if (first != '{' && first != '[') {
            throw IOException("Non-JSON response from JioSaavn")
        }
        val parsed = strictJson.parseToJsonElement(trimmed)
        if (parsed !is JsonObject && parsed !is JsonArray) {
            throw IOException("Unexpected JSON root from JioSaavn")
        }
        return parsed
    }

    private fun looksLikeTrack(obj: JsonObject): Boolean =
        obj.stringValue("id") != null &&
            (obj.stringValue("title") != null || obj.stringValue("song") != null)

    private fun parseTrackObject(obj: JsonObject): JioSaavnTrack? {
        val type = obj.stringValue("type")?.trim()
        if (!type.isNullOrEmpty() && !type.equals("song", ignoreCase = true)) return null
        val id = obj.stringValue("id")?.takeIf { it.isNotBlank() } ?: return null
        val rawTitle = obj.stringValue("title")?.takeIf { it.isNotBlank() }
            ?: obj.stringValue("song")?.takeIf { it.isNotBlank() }
            ?: return null
        val title = JioSaavnCrypto.unescapeHtml(rawTitle).trim()
        if (title.isEmpty()) return null

        // PHP api.php serializes empty `more_info` as `[]` or `false`; guard with safe cast.
        val moreInfo = obj["more_info"] as? JsonObject

        val artist = extractArtists(obj, moreInfo)
        val rawAlbum = moreInfo?.stringValue("album")?.takeIf { it.isNotBlank() }
            ?: obj.stringValue("album")?.takeIf { it.isNotBlank() }
        val album = rawAlbum?.let { JioSaavnCrypto.unescapeHtml(it).trim().takeIf(String::isNotEmpty) }

        val durationSec = moreInfo?.longValue("duration") ?: obj.longValue("duration")
        val durationMs = durationSec?.takeIf { it > 0L }?.times(1000L)

        val artworkUrl = JioSaavnCrypto.upgradeArtworkUrl(obj.stringValue("image"))

        // Read strictly `encrypted_media_url` (never `encrypted_drm_media_url` or `media_preview_url`).
        val encryptedMediaUrl = moreInfo?.stringValue("encrypted_media_url")?.takeIf { it.isNotBlank() }
            ?: obj.stringValue("encrypted_media_url")?.takeIf { it.isNotBlank() }

        val has320Kbps = moreInfo?.boolValue("320kbps") ?: obj.boolValue("320kbps") ?: false

        return JioSaavnTrack(
            id = id,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
            encryptedMediaUrl = encryptedMediaUrl,
            has320Kbps = has320Kbps,
        )
    }

    private fun extractArtists(obj: JsonObject, moreInfo: JsonObject?): String {
        val artistMap = moreInfo?.get("artistMap") as? JsonObject
        if (artistMap != null) {
            val primary = extractArtistNames(artistMap["primary_artists"])
            val featured = extractArtistNames(artistMap["featured_artists"])
            val combined = (primary + featured).distinctBy { it.lowercase(Locale.ROOT) }
            if (combined.isNotEmpty()) return combined.joinToString(", ")

            val generic = extractArtistNames(artistMap["artists"]).distinctBy { it.lowercase(Locale.ROOT) }
            if (generic.isNotEmpty()) return generic.joinToString(", ")
        }

        val explicitArtists = moreInfo?.stringValue("primary_artists")?.takeIf { it.isNotBlank() }
            ?: obj.stringValue("primary_artists")?.takeIf { it.isNotBlank() }
            ?: moreInfo?.stringValue("singers")?.takeIf { it.isNotBlank() }
            ?: obj.stringValue("singers")?.takeIf { it.isNotBlank() }
        val fallbackRaw = explicitArtists
            ?: obj.stringValue("subtitle")?.takeIf { it.isNotBlank() }?.substringBefore(" - ")
            ?: return ""

        val cleanedParts = fallbackRaw
            .split(',')
            .map { JioSaavnCrypto.unescapeHtml(it).trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }

        return cleanedParts.joinToString(", ")
    }

    private fun extractArtistNames(elem: JsonElement?): List<String> {
        val arr = elem as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val name = (item as? JsonObject)?.stringValue("name") ?: return@mapNotNull null
            JioSaavnCrypto.unescapeHtml(name).trim().takeIf { it.isNotEmpty() }
        }
    }

    private fun JsonObject.stringValue(key: String): String? {
        val prim = this[key] as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        return prim.content
    }

    private fun JsonObject.longValue(key: String): Long? {
        val prim = this[key] as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        return prim.content.trim().toLongOrNull()
    }

    private fun JsonObject.boolValue(key: String): Boolean? {
        val prim = this[key] as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        return when (prim.content.trim().lowercase(Locale.ROOT)) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }

    private fun keyOf(vararg parts: String): String =
        parts.joinToString("|") { "${it.length}:$it" }

    companion object {
        private const val TAG = "JioSaavnClient"
        const val DEFAULT_ENDPOINT = "https://www.jiosaavn.com/api.php"
        private val DEFAULT_ENDPOINT_URL: HttpUrl = DEFAULT_ENDPOINT.toHttpUrl()
        private const val SEARCH_TTL_MS = 10 * 60 * 1000L
        private const val DETAIL_TTL_MS = 10 * 60 * 1000L
        private const val MAX_SEARCH_LIMIT = 30
        private const val MAX_RESPONSE_BYTES = 1 * 1024 * 1024
        private const val CALL_TIMEOUT_SEC = 15L
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        internal fun parseEndpointConfig(raw: String): EndpointConfig {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                return EndpointConfig.Valid(DEFAULT_ENDPOINT_URL, isCustom = false)
            }
            val parsed = trimmed.toHttpUrlOrNull()
                ?: return EndpointConfig.Invalid("Custom API endpoint must be a valid HTTPS URL")
            if (!parsed.scheme.equals("https", ignoreCase = true)) {
                return EndpointConfig.Invalid("Custom API endpoint must use HTTPS")
            }
            if (!ModuleUrlGuard.isSafeRemoteUrl(trimmed) || SecretGuard.containsSecret(trimmed)) {
                return EndpointConfig.Invalid("Custom API endpoint blocked by security guard")
            }
            val sanitized = parsed.newBuilder().fragment(null).build()
            return EndpointConfig.Valid(sanitized, isCustom = true)
        }
    }
}
