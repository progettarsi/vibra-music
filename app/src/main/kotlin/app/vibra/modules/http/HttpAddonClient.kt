/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.http

import app.vibra.modules.core.DeviceDecoders
import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.core.ExternalTrackMetadata
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.SharedCalls
import app.vibra.modules.security.ModuleUrlGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

class HttpAddonException(message: String) : Exception(message)
class HttpAddonUnavailable(message: String) : Exception(message)
class HttpAddonNotFound : Exception("Track not held by this addon")
class BitChordExclusiveAuthException : Exception("This addon requires the official BitChord app")

/**
 * Unified HTTP client speaking both BitChord Addon and Mochy WebModule protocols.
 */
class HttpAddonClient(
    rawBaseUrl: String,
    private val moduleId: String,
    private val moduleName: String,
    baseHttpClient: OkHttpClient,
    private val initialManifest: HttpAddonManifest? = null,
) {
    val baseUrl: String = normalizeBase(rawBaseUrl)

    private val client: OkHttpClient = ModuleUrlGuard.buildSandboxedClient(baseHttpClient)
        .newBuilder()
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manifests = SharedCalls<HttpAddonManifest>(MANIFEST_TTL_MS, calls)
    private val searches = SharedCalls<List<HttpSearchTrack>>(SEARCH_TTL_MS, calls)
    private val streams = SharedCalls<HttpStreamResponse>(STREAM_TTL_MS, calls)

    @Volatile
    private var quietUntilMs = 0L

    @Volatile
    var bitchordAuthRequired: Boolean = initialManifest?.requiresBitChordAuth == true
        private set

    @Volatile
    private var usesMonochromeSearchEndpoint: Boolean = false

    @Volatile
    private var usesMonochromeTrackEndpoint: Boolean = false

    suspend fun manifest(): Result<HttpAddonManifest> = manifests.get(baseUrl) {
        val text = fetchBody(manifestUrl(baseUrl), allowAuthChallenge = true)
        val parsed = HttpAddonManifest.parse(text)?.first
            ?: throw HttpAddonException("Invalid manifest JSON")
        if (parsed.requiresBitChordAuth) {
            bitchordAuthRequired = true
            throw BitChordExclusiveAuthException()
        }
        parsed
    }

    suspend fun probeSearch(): Result<Int> = runCatching {
        val text = try {
            fetchBody(buildUrl(listOf("search"), mapOf("q" to PROBE_QUERY)), allowAuthChallenge = true)
        } catch (notFound: HttpAddonNotFound) {
            val mono = fetchBody(buildUrl(listOf("search", "tracks"), mapOf("q" to PROBE_QUERY, "limit" to "1")), allowAuthChallenge = true)
            usesMonochromeSearchEndpoint = true
            mono
        }
        json.decodeFromString(HttpSearchResponse.serializer(), text).tracks.size
    }

    suspend fun search(
        query: String,
        tier: String,
        title: String = "",
        artist: String = "",
        fieldValues: Map<String, String> = emptyMap(),
        preferAtmos: Boolean = false,
    ): Result<List<HttpSearchTrack>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Result.success(emptyList())
        val params = buildParams(tier = tier, stereoOnly = !preferAtmos, fieldValues = fieldValues) +
            listOf("title" to title.trim(), "artist" to artist.trim()).filter { it.second.isNotEmpty() } +
            ("q" to trimmed)
        val key = keyOf(trimmed, params.toString())
        return searches.get(key) {
            val text = if (usesMonochromeSearchEndpoint) {
                fetchBody(buildUrl(listOf("search", "tracks"), mapOf("q" to trimmed, "limit" to "10")), allowAuthChallenge = true)
            } else {
                try {
                    fetchBody(buildUrl(listOf("search"), params), allowAuthChallenge = true)
                } catch (notFound: HttpAddonNotFound) {
                    val mono = fetchBody(buildUrl(listOf("search", "tracks"), mapOf("q" to trimmed, "limit" to "10")), allowAuthChallenge = true)
                    usesMonochromeSearchEndpoint = true
                    mono
                }
            }
            json.decodeFromString(HttpSearchResponse.serializer(), text).tracks
        }
    }

    suspend fun stream(
        trackId: String,
        tier: String,
        stereoOnly: Boolean = false,
        fieldValues: Map<String, String> = emptyMap(),
    ): Result<HttpStreamResponse> {
        val params = buildParams(tier = tier, stereoOnly = stereoOnly, fieldValues = fieldValues)
        val key = keyOf(trackId, params.toString())
        return streams.get(key) {
            if (usesMonochromeTrackEndpoint) {
                probeMonochromeTrack(trackId) ?: throw HttpAddonNotFound()
            } else {
                try {
                    val text = fetchBody(buildUrl(listOf("stream", trackId), params), allowAuthChallenge = true)
                    json.decodeFromString(HttpStreamResponse.serializer(), text)
                } catch (notFound: HttpAddonNotFound) {
                    probeMonochromeTrack(trackId)?.also {
                        usesMonochromeTrackEndpoint = true
                    } ?: throw notFound
                }
            }
        }
    }

    private suspend fun probeMonochromeTrack(trackId: String): HttpStreamResponse? = withContext(Dispatchers.IO) {
        val url = buildUrl(listOf("track", trackId), emptyMap())
        val resp = runCatching {
            ModuleUrlGuard.probePrefixBytes(
                client = client,
                moduleId = moduleId,
                url = url,
                headers = mapOf("User-Agent" to BROWSER_USER_AGENT, "Range" to "bytes=0-41"),
                prefixBytes = 42,
            )
        }.getOrNull() ?: return@withContext null
        if (!resp.isSuccessful) return@withContext null
        val flac = parseFlacHeader(resp.body) ?: return@withContext null
        HttpStreamResponse(
            url = url,
            headers = mapOf("User-Agent" to BROWSER_USER_AGENT),
            format = "flac",
            quality = flac.label,
            codec = "flac",
            sampleRate = flac.sampleRate.toDouble(),
            bitDepth = flac.bitsPerSample.toDouble(),
        )
    }

    suspend fun lyrics(track: ExternalTrackQuery, fieldValues: Map<String, String> = emptyMap()): String? {
        val params = songParams(track, fieldValues)
        val text = runCatching { fetchBody(buildUrl(listOf("lyrics"), params), allowAuthChallenge = false) }.getOrNull()
            ?: return null
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: return text.takeIf { it.isNotBlank() && !it.trimStart().startsWith("{") }
        return listOf("syncedLyrics", "lrc", "lyrics", "plainLyrics")
            .firstNotNullOfOrNull { (obj[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
    }

    suspend fun metadata(track: ExternalTrackQuery, fieldValues: Map<String, String> = emptyMap()): ExternalTrackMetadata? {
        val params = songParams(track, fieldValues)
        val text = runCatching { fetchBody(buildUrl(listOf("metadata"), params), allowAuthChallenge = false) }.getOrNull()
            ?: return null
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val found = ExternalTrackMetadata(
            album = obj.text("album"),
            releaseDate = obj.text("releaseDate") ?: obj.text("released") ?: obj.text("year"),
            genres = obj.stringList("genres").ifEmpty { listOfNotNull(obj.text("genre")) },
            writers = obj.stringList("writers"),
            producers = obj.stringList("producers"),
            label = obj.text("label"),
            about = obj.text("about") ?: obj.text("description"),
            coverUrl = (obj.text("coverUrl") ?: obj.text("cover") ?: obj.text("artwork"))
                ?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
            isrc = obj.text("isrc"),
        )
        return found.takeIf { it != ExternalTrackMetadata() }
    }

    fun toExternalAudioStream(
        response: HttpStreamResponse,
        matchedTitle: String,
        matchedArtist: String,
        matchedDurationMs: Long?,
        confidence: Float,
        allowsDownload: Boolean,
        requiresLosslessOutput: Boolean,
        rowIsAtmos: Boolean = false,
    ): ExternalAudioStream? {
        if (response.isEncrypted) return null
        val url = response.resolvedUrl.trim().takeIf { it.isNotEmpty() && ModuleUrlGuard.isSafeRemoteUrl(it) } ?: return null

        val statedTransport = listOfNotNull(
            response.manifest?.ifBlank { null },
            response.mediaType?.ifBlank { null },
            response.mimeType?.ifBlank { null },
            response.format.ifBlank { null },
        ).joinToString(" ").lowercase()
        val cleanUrl = url.substringBefore('?')
        val format = when {
            "hls" in statedTransport || "m3u8" in statedTransport || cleanUrl.endsWith(".m3u8", true) ->
                ExternalStreamFormat.HLS
            "dash" in statedTransport || "mpd" in statedTransport || cleanUrl.endsWith(".mpd", true) ->
                ExternalStreamFormat.DASH
            else -> ExternalStreamFormat.PROGRESSIVE
        }

        val rawCodec = response.codec?.ifBlank { null }
            ?: response.fileCodec?.ifBlank { null }
            ?: response.container?.ifBlank { null }
            ?: response.format.ifBlank { null }
            ?: cleanUrl.substringAfterLast('.', "")
        val normalizedCodec = normalizeCodec(rawCodec)
        val isAtmos = rowIsAtmos || response.isDolbyAtmos
        val codec = if (isAtmos && (normalizedCodec == null || normalizedCodec == "E-AC-3")) "DOLBY ATMOS" else normalizedCodec
        val rate = response.sampleRateHz
        val bits = response.bits
        val kbps = response.kbps
        val explicitQuality = listOfNotNull(
            response.quality.ifBlank { null },
            response.audioQuality.ifBlank { null },
        ).firstOrNull()
        val qualityLabel = explicitQuality ?: listOfNotNull(
            codec,
            bits?.let { "$it-bit" },
            rate?.let { "${it / 1000.0} kHz".replace(".0 ", " ") },
            kbps?.let { "$it kbps" },
        ).joinToString(" · ").ifBlank { "Stream" }

        return ExternalAudioStream(
            url = url,
            format = format,
            headers = ModuleUrlGuard.sanitizeHeaders(response.headers),
            sourceId = moduleId,
            sourceLabel = moduleName,
            qualityLabel = qualityLabel,
            codec = codec,
            sampleRateHz = rate,
            bitDepth = bits,
            bitrateKbps = kbps,
            isDolbyAtmos = isAtmos,
            allowsDownload = allowsDownload,
            requiresLosslessOutput = requiresLosslessOutput,
            matchedTitle = matchedTitle,
            matchedArtist = matchedArtist,
            matchedDurationMs = matchedDurationMs,
            confidence = confidence,
        )
    }

    fun clear() {
        manifests.clear()
        searches.clear()
        streams.clear()
        quietUntilMs = 0L
    }

    internal suspend fun buildParams(
        tier: String,
        stereoOnly: Boolean,
        fieldValues: Map<String, String>,
    ): Map<String, String> {
        val m = initialManifest ?: manifests.get(baseUrl) {
            HttpAddonManifest.parse(fetchBody(manifestUrl(baseUrl), allowAuthChallenge = false))?.first
                ?: HttpAddonManifest()
        }.getOrNull()
        val params = LinkedHashMap<String, String>()
        m?.settings.orEmpty().forEach { s ->
            val key = s.key.takeIf { it.isNotBlank() } ?: return@forEach
            s.defaultValue?.let { params[key] = it }
        }
        fieldValues.forEach { (k, v) -> if (k.isNotBlank() && v.isNotEmpty()) params[k] = v }

        val qualitySetting = m?.setting(QUALITY_KEY)
        val qualityKey = qualitySetting?.key ?: QUALITY_KEY
        val qualityOptions = qualitySetting?.optionValues.orEmpty()
        val pickedQuality = fieldValues[qualityKey]?.takeIf { it.isNotEmpty() }
        params[qualityKey] = resolveQualityValue(tier, pickedQuality, qualityOptions, qualitySetting?.defaultValue)

        val atmosSetting = m?.setting(ATMOS_KEY)
        val atmosKey = atmosSetting?.key ?: ATMOS_KEY
        val atmosOptions = atmosSetting?.optionValues.orEmpty()
        if (stereoOnly) {
            if (atmosSetting == null) {
                params.remove(atmosKey)
            } else {
                params[atmosKey] = atmosOptions.firstOrNull { ATMOS_OFF_WORDS.matches(it) } ?: "0"
            }
        } else if (DeviceDecoders.supportsAtmos()) {
            params.putIfAbsent(atmosKey, atmosOptions.firstOrNull { ATMOS_ON_WORDS.matches(it) } ?: "auto")
        }
        return params
    }

    private fun resolveQualityValue(
        tier: String,
        picked: String?,
        offered: List<String>,
        defaultValue: String?,
    ): String {
        if (offered.isEmpty()) return TIDAL_TIER_MAP[tier.lowercase()] ?: tier
        if (picked != null && picked in offered) return picked
        if (tier in offered) return tier
        val hiRes = offered.filter { HI_RES_WORDS.containsMatchIn(it) }
        val lossless = offered.filter { LOSSLESS_WORDS.containsMatchIn(it) && it !in hiRes }
        val lossy = offered.filter { it !in hiRes && it !in lossless }
        val high = lossy.firstOrNull { HIGH_WORDS.containsMatchIn(it) }
        return when (tier.lowercase()) {
            TIER_HIRES -> hiRes.firstOrNull() ?: lossless.firstOrNull()
            TIER_LOSSLESS -> lossless.firstOrNull() ?: hiRes.firstOrNull()
            TIER_LOW -> lossy.firstOrNull { LOW_WORDS.containsMatchIn(it) } ?: high
            else -> high ?: lossy.firstOrNull()
        } ?: defaultValue ?: offered.first()
    }

    private fun songParams(track: ExternalTrackQuery, fieldValues: Map<String, String>): Map<String, String> =
        buildMap {
            put("title", track.title)
            put("artist", track.artists.joinToString(", "))
            track.album?.let { put("album", it) }
            track.durationMs?.let { put("duration", (it / 1000L).toString()) }
            track.isrc?.let { put("isrc", it) }
            fieldValues.forEach { (k, v) -> if (v.isNotEmpty()) put(k, v) }
        }

    private fun buildUrl(segments: List<String>, params: Map<String, String>): String {
        val parsed = baseUrl.toHttpUrlOrNull() ?: throw HttpAddonException("Invalid addon URL")
        val builder = parsed.newBuilder()
        segments.forEach(builder::addPathSegment)
        params.forEach { (k, v) -> builder.addQueryParameter(k, v) }
        return builder.build().toString()
    }

    private suspend fun fetchBody(url: String, allowAuthChallenge: Boolean): String = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            val waitUntil = quietUntilMs - System.currentTimeMillis()
            if (waitUntil > 0L) delay(waitUntil)

            val response = try {
                ModuleUrlGuard.executeSandboxed(
                    client = client,
                    moduleId = moduleId,
                    url = url,
                    headers = mapOf("Accept" to "application/json", "User-Agent" to USER_AGENT),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw HttpAddonUnavailable(e.message ?: "Network error")
            }

            val wwwAuth = response.headers["www-authenticate"].orEmpty()
            if (allowAuthChallenge && response.code == 401 && wwwAuth.trimStart().startsWith("BitChord", ignoreCase = true)) {
                bitchordAuthRequired = true
                throw BitChordExclusiveAuthException()
            }

            when {
                response.isSuccessful -> {
                    return@withContext response.text.takeIf { it.isNotBlank() }
                        ?: throw HttpAddonException("Empty response")
                }
                response.code == 404 -> throw HttpAddonNotFound()
                response.code >= 500 -> throw HttpAddonUnavailable("HTTP ${response.code}")
                response.code != 429 -> throw HttpAddonException("HTTP ${response.code}")
                attempt >= MAX_RETRIES -> throw HttpAddonUnavailable("Rate limited (HTTP 429)")
                else -> {
                    val waitMs = retryAfterMs(response.headers["retry-after"], attempt)
                    Timber.tag(TAG).d("HTTP 429 from %s, backing off %d ms", ModuleUrlGuard.redactUrl(url), waitMs)
                    quietUntilMs = System.currentTimeMillis() + waitMs
                    attempt++
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw HttpAddonException("Unreachable")
    }

    private fun retryAfterMs(header: String?, attempt: Int): Long {
        val stated = header?.trim()?.toDoubleOrNull()?.times(1000.0)?.toLong()
        return (stated ?: (BACKOFF_BASE_MS shl attempt)).coerceIn(BACKOFF_BASE_MS, BACKOFF_CAP_MS)
    }

    private fun normalizeCodec(raw: String): String? = when (raw.trim().lowercase()) {
        "flac" -> "FLAC"
        "alac" -> "ALAC"
        "aac", "mp4a", "m4a", "mp4" -> "AAC"
        "opus", "webm" -> "Opus"
        "mp3", "mpeg" -> "MP3"
        "eac3-joc", "eac3_joc", "ec3-joc", "ec+3", "atmos" -> "DOLBY ATMOS"
        "eac3", "ec-3", "e-ac-3" -> "E-AC-3"
        "ac3", "ac-3" -> "AC-3"
        else -> null
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.stringList(key: String): List<String> = when (val value = this[key]) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
        is JsonPrimitive -> value.contentOrNull?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        else -> emptyList()
    }

    private fun keyOf(vararg parts: String) = parts.joinToString("|") { "${it.length}:$it" }

    companion object {
        private const val TAG = "HttpAddonClient"
        private const val USER_AGENT = "Vibra/1.8"
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
        private const val PROBE_QUERY = "music"
        private const val MANIFEST_TTL_MS = 10 * 60 * 1000L
        private const val SEARCH_TTL_MS = 10 * 60 * 1000L
        private const val STREAM_TTL_MS = 5 * 60 * 1000L
        private const val MAX_RETRIES = 2
        private const val BACKOFF_BASE_MS = 500L
        private const val BACKOFF_CAP_MS = 8_000L

        const val QUALITY_KEY = "quality"
        const val ATMOS_KEY = "atmos"
        const val TIER_HIRES = "hires"
        const val TIER_LOSSLESS = "lossless"
        const val TIER_HIGH = "high"
        const val TIER_LOW = "low"

        private val TIDAL_TIER_MAP = mapOf(
            TIER_HIRES to "HI_RES_LOSSLESS",
            TIER_LOSSLESS to "LOSSLESS",
            TIER_HIGH to "HIGH",
            TIER_LOW to "LOW",
        )
        private val HI_RES_WORDS = Regex("""hi[-_ ]?res|24[-_ ]?bit|max""", RegexOption.IGNORE_CASE)
        private val LOSSLESS_WORDS = Regex("""lossless|flac|alac|hi[-_ ]?fi|\bcd\b|16[-_ ]?bit""", RegexOption.IGNORE_CASE)
        private val HIGH_WORDS = Regex("""high|320|256|normal|standard""", RegexOption.IGNORE_CASE)
        private val LOW_WORDS = Regex("""low|96|128|min""", RegexOption.IGNORE_CASE)
        private val ATMOS_ON_WORDS = Regex("""auto|on|1|true|yes|always""", RegexOption.IGNORE_CASE)
        private val ATMOS_OFF_WORDS = Regex("""off|0|false|no|none|never|stereo""", RegexOption.IGNORE_CASE)

        fun normalizeBase(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            val lastSegment = trimmed.substringAfterLast('/', "")
            return if (lastSegment.endsWith(".json", ignoreCase = true) && trimmed.contains("://")) {
                trimmed.dropLast(lastSegment.length).trimEnd('/')
            } else {
                trimmed
            }
        }

        fun manifestUrl(base: String): String = "$base/manifest.json"

        internal data class FlacHeaderInfo(val bitsPerSample: Int, val sampleRate: Int) {
            val label: String
                get() {
                    val hiRes = bitsPerSample > 16 || sampleRate > 48_000
                    val prefix = if (hiRes) "Hi-Res FLAC" else "FLAC"
                    val rate = if (sampleRate % 1000 == 0) {
                        "${sampleRate / 1000}"
                    } else {
                        String.format(java.util.Locale.US, "%.1f", sampleRate / 1000.0)
                    }
                    return "$prefix · $bitsPerSample-bit / $rate kHz"
                }
        }

        internal fun parseFlacHeader(bytes: ByteArray): FlacHeaderInfo? {
            if (bytes.size < 4 || bytes.copyOfRange(0, 4).decodeToString() != "fLaC") return null
            if (bytes.size < 26) return FlacHeaderInfo(16, 44_100)
            val b = bytes.copyOfRange(8, 26).map { it.toInt() and 0xFF }
            val sampleRate = (b[10] shl 12) or (b[11] shl 4) or (b[12] shr 4)
            val bits = (((b[12] and 0x01) shl 4) or (b[13] shr 4)) + 1
            return if (sampleRate in 8_000..768_000 && bits in 8..32) {
                FlacHeaderInfo(bits, sampleRate)
            } else {
                FlacHeaderInfo(16, 44_100)
            }
        }
    }
}
