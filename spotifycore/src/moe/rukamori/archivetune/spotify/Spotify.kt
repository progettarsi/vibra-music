/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.spotify

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.ConnectionPool
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyImage
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistOwner
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTracksRef
import moe.rukamori.archivetune.spotify.models.SpotifyRecommendations
import moe.rukamori.archivetune.spotify.models.SpotifySavedAlbum
import moe.rukamori.archivetune.spotify.models.SpotifySavedTrack
import moe.rukamori.archivetune.spotify.models.SpotifySearchResult
import moe.rukamori.archivetune.spotify.models.SpotifySimpleAlbum
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import moe.rukamori.archivetune.spotify.models.SpotifyUser

/**
 * Spotify API client that uses the internal GraphQL API (api-partner.spotify.com)
 * for most operations, falling back to the public REST API (api.spotify.com/v1/)
 * only for endpoints without a GraphQL equivalent (top tracks/artists,
 * recommendations, related artists).
 *
 * GraphQL persisted-query hashes sourced from:
 * https://github.com/sonic-liberation/hetu_spotify_gql_client
 */
object Spotify {
    @Volatile
    var accessToken: String? = null

    // Vibra: optional client-token for Pathfinder GQL endpoints that request it.
    @Volatile
    var clientToken: String? = null

    private const val GQL_URL = "https://api-partner.spotify.com/pathfinder/v2/query"
    private const val MAX_IN_FLIGHT_RETRY_AFTER_SEC = 15L
    private const val MAX_COOLDOWN_RETRY_AFTER_SEC = 600L
    private const val LIBRARY_BATCH_LIMIT = 40

    fun parseRetryAfterSeconds(
        rawHeader: String?,
        attempt: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val fallback = (1L shl attempt.coerceIn(0, 3)).coerceAtLeast(2L)
        if (rawHeader.isNullOrBlank()) return fallback
        val trimmed = rawHeader.trim()
        trimmed.toLongOrNull()?.let { sec ->
            return sec.coerceIn(1L, MAX_COOLDOWN_RETRY_AFTER_SEC)
        }
        val parsedMs =
            runCatching {
                java.time.ZonedDateTime.parse(trimmed, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
        if (parsedMs != null) {
            val deltaSec = ((parsedMs - nowMs) / 1_000L).coerceAtLeast(1L)
            return deltaSec.coerceIn(1L, MAX_COOLDOWN_RETRY_AFTER_SEC)
        }
        return fallback
    }

    private fun transientBackoffMs(attempt: Int): Long =
        ((600L shl attempt.coerceIn(0, 3)).coerceAtMost(5_000L)) + (100L..400L).random()

    private fun randomUserAgent(): String {
        val osOptions =
            arrayOf(
                "Windows NT 10.0; Win64; x64",
                "Macintosh; Intel Mac OS X 10_15_7",
                "X11; Linux x86_64",
            )
        val chromeBase = 140
        val chromeMajor = chromeBase - (0..4).random()
        val chromePatch = (0..499).random()
        val os = osOptions.random()
        return "Mozilla/5.0 ($os) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$chromeMajor.0.$chromePatch.0 Safari/537.36"
    }

    private val json =
        Json {
            isLenient = true
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

    // Allocate ConnectionPools OUTSIDE Ktor OkHttp engine config {} so evictConnections() actually evicts them.
    private val restConnectionPool = ConnectionPool(5, 2, TimeUnit.MINUTES)
    private val gqlConnectionPool = ConnectionPool(5, 2, TimeUnit.MINUTES)

    @Volatile
    var healthLogger: ((category: String, message: String) -> Unit)? = null

    @Volatile
    var onRealTrafficSuccess: (() -> Unit)? = null

    fun evictConnections(reason: String) {
        runCatchingCancellable { restConnectionPool.evictAll() }
        runCatchingCancellable { gqlConnectionPool.evictAll() }
        healthLogger?.invoke("SPOTIFY", "evictConnections reason=$reason")
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.failure(failure)
        }

    private val restClient by lazy {
        HttpClient(OkHttp) {
            install(ContentNegotiation) {
                json(json)
            }
            engine {
                config {
                    connectionPool(restConnectionPool)
                    connectTimeout(10, TimeUnit.SECONDS)
                    readTimeout(20, TimeUnit.SECONDS)
                    writeTimeout(15, TimeUnit.SECONDS)
                    callTimeout(25, TimeUnit.SECONDS)
                    addInterceptor { chain ->
                        val response = chain.proceed(chain.request())
                        onRealTrafficSuccess?.invoke()
                        response
                    }
                }
            }
            defaultRequest {
                url("https://api.spotify.com/v1/")
                header("User-Agent", randomUserAgent())
                header("app-platform", "WebPlayer")
                header("Origin", "https://open.spotify.com")
                header("Referer", "https://open.spotify.com/")
            }
            expectSuccess = false
        }
    }

    private val gqlClient by lazy {
        HttpClient(OkHttp) {
            engine {
                config {
                    connectionPool(gqlConnectionPool)
                    connectTimeout(10, TimeUnit.SECONDS)
                    readTimeout(25, TimeUnit.SECONDS)
                    writeTimeout(15, TimeUnit.SECONDS)
                    callTimeout(30, TimeUnit.SECONDS)
                    addInterceptor { chain ->
                        val response = chain.proceed(chain.request())
                        onRealTrafficSuccess?.invoke()
                        response
                    }
                }
            }
            defaultRequest {
                header("User-Agent", randomUserAgent())
                header("app-platform", "WebPlayer")
                header("Origin", "https://open.spotify.com")
                header("Referer", "https://open.spotify.com/")
                header("Accept", "application/json")
            }
            expectSuccess = false
        }
    }

    class SpotifyException(
        val statusCode: Int,
        override val message: String,
        val retryAfterSec: Long = 0,
        cause: Throwable? = null,
    ) : Exception(message, cause)

    @Volatile
    var logger: ((level: String, message: String) -> Unit)? = null

    private fun log(
        level: String,
        message: String,
    ) {
        logger?.invoke(level, message)
    }

    // ── JSON navigation helpers ──────────────────────────────────────────

    private fun JsonObject.obj(key: String): JsonObject? =
        try {
            this[key]?.takeIf { it !is JsonNull }?.jsonObject
        } catch (_: Exception) {
            null
        }

    private fun JsonObject.str(key: String): String? =
        try {
            this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull
        } catch (_: Exception) {
            null
        }

    private fun JsonObject.int(key: String): Int? =
        try {
            this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
        } catch (_: Exception) {
            null
        }

    private fun JsonObject.arr(key: String): JsonArray? =
        try {
            this[key]?.takeIf { it !is JsonNull }?.jsonArray
        } catch (_: Exception) {
            null
        }

    private fun JsonObject.bool(key: String): Boolean? =
        try {
            this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull
        } catch (_: Exception) {
            null
        }

    // ── GraphQL core ─────────────────────────────────────────────────────

    /**
     * Callback invoked when a GQL hash is rejected (PersistedQueryNotFound).
     * The app module sets this to trigger a remote hash refresh.
     */
    @Volatile
    var onHashExpired: ((operationName: String) -> Unit)? = null

    private suspend fun graphqlPost(
        operationName: String,
        variables: JsonObject = buildJsonObject {},
    ): JsonObject {
        val token =
            accessToken ?: throw SpotifyException(401, "Not authenticated").also {
                log("E", "GQL $operationName — no token")
            }

        val primaryHash = SpotifyHashProvider.getHash(operationName)
        val hashCandidates =
            buildList {
                add(primaryHash)
                SpotifyHashProvider.getPreviousHash(operationName)?.let { prev ->
                    if (prev != primaryHash) add(prev)
                }
            }

        for ((hashIdx, sha256Hash) in hashCandidates.withIndex()) {
            val body = buildGqlBody(operationName, sha256Hash, variables)
            val result = executeGqlWithRetries(operationName, token, body)

            if (result.isPersistedQueryNotFound) {
                if (hashIdx < hashCandidates.lastIndex) {
                    log("W", "GQL $operationName hash rejected, trying previous_hash")
                    continue
                }
                log("E", "GQL $operationName all known hashes rejected, triggering remote refresh")
                onHashExpired?.invoke(operationName)
                throw SpotifyException(412, "PersistedQueryNotFound for $operationName — hash may have rotated")
            }

            return result.json!!
        }

        throw SpotifyException(412, "No valid hash found for $operationName")
    }

    private fun buildGqlBody(
        operationName: String,
        sha256Hash: String,
        variables: JsonObject,
    ): JsonObject =
        buildJsonObject {
            put("variables", variables)
            put("operationName", operationName)
            putJsonObject("extensions") {
                putJsonObject("persistedQuery") {
                    put("version", 1)
                    put("sha256Hash", sha256Hash)
                }
            }
        }

    private class GqlResult(
        val json: JsonObject?,
        val isPersistedQueryNotFound: Boolean,
    )

    private suspend fun executeGqlWithRetries(
        operationName: String,
        token: String,
        body: JsonObject,
    ): GqlResult {
        val maxRetries = 3
        for (attempt in 0 until maxRetries) {
            log(
                "D",
                "GQL POST $operationName" +
                    if (attempt > 0) " [retry $attempt]" else "",
            )

            val response =
                try {
                    gqlClient.post(GQL_URL) {
                        header("Authorization", "Bearer $token")
                        clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                        setBody(
                            TextContent(
                                body.toString(),
                                ContentType.Application.Json.withParameter("charset", "UTF-8"),
                            ),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: java.io.IOException) {
                    if (attempt >= maxRetries - 1) throw e
                    log("W", "GQL $operationName IO error (${e.javaClass.simpleName}), retrying (${attempt + 1}/$maxRetries)")
                    delay(transientBackoffMs(attempt))
                    continue
                }

            log("D", "GQL POST $operationName -> ${response.status.value}")

            if (response.status == HttpStatusCode.Unauthorized) {
                throw SpotifyException(401, "Token expired or invalid")
            }
            if (response.status == HttpStatusCode.TooManyRequests) {
                val retryAfter = parseRetryAfterSeconds(response.headers["Retry-After"], attempt)
                // Vibra: never block coroutines for long Retry-After windows; defer via WorkManager cooldown.
                if (retryAfter > MAX_IN_FLIGHT_RETRY_AFTER_SEC || attempt >= maxRetries - 1) {
                    log("W", "GQL $operationName -> 429, deferring cooldown (${retryAfter}s)")
                    throw SpotifyRateLimitedException(retryAfter)
                }
                log("W", "GQL $operationName -> 429, waiting ${retryAfter}s (attempt ${attempt + 1}/$maxRetries)")
                delay(retryAfter * 1000L + (150L..450L).random())
                continue
            }
            if (response.status == HttpStatusCode.PreconditionFailed) {
                return GqlResult(json = null, isPersistedQueryNotFound = true)
            }
            if (response.status.value == 408 || response.status.value in 500..599) {
                if (attempt < maxRetries - 1) {
                    log("W", "GQL $operationName -> ${response.status.value}, retrying (${attempt + 1}/$maxRetries)")
                    delay(transientBackoffMs(attempt))
                    continue
                }
                log("E", "GQL $operationName FAILED: ${response.status.value}")
                throw SpotifyException(response.status.value, "GraphQL error ${response.status.value}")
            }
            if (response.status.value !in 200..299) {
                // Vibra: responses and token prefixes must never reach the import logs.
                log("E", "GQL $operationName FAILED: ${response.status.value}")
                throw SpotifyException(response.status.value, "GraphQL error ${response.status.value}")
            }

            val responseJson = json.parseToJsonElement(response.bodyAsText()).jsonObject

            val errors = responseJson.arr("errors")
            if (errors != null && errors.isNotEmpty()) {
                val errorMsg = errors[0].jsonObject.str("message") ?: "Unknown GraphQL error"
                if (errorMsg.contains("PersistedQueryNotFound", ignoreCase = true)) {
                    return GqlResult(json = null, isPersistedQueryNotFound = true)
                }
                log("E", "GQL $operationName returned error: $errorMsg")
                throw SpotifyException(400, "GraphQL: $errorMsg")
            }

            return GqlResult(json = responseJson, isPersistedQueryNotFound = false)
        }

        throw SpotifyRateLimitedException(MAX_IN_FLIGHT_RETRY_AFTER_SEC)
    }

    // ── REST core (fallback for endpoints without GQL equivalent) ────────

    private suspend inline fun <reified T> authenticatedGet(
        endpoint: String,
        failFastOn429: Boolean = false,
        crossinline block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {},
    ): T {
        val token =
            accessToken ?: throw SpotifyException(401, "Not authenticated").also {
                log("E", "REST $endpoint — no token")
            }

        val maxRetries = if (failFastOn429) 1 else 3
        for (attempt in 0 until maxRetries) {
            log(
                "D",
                "REST GET $endpoint" +
                    if (attempt > 0) " [retry $attempt]" else "",
            )
            val response =
                try {
                    restClient.get(endpoint) {
                        header("Authorization", "Bearer $token")
                        clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                        block()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: java.io.IOException) {
                    if (attempt >= maxRetries - 1) throw e
                    log("W", "REST GET $endpoint IO error (${e.javaClass.simpleName}), retrying (${attempt + 1}/$maxRetries)")
                    delay(transientBackoffMs(attempt))
                    continue
                }
            log("D", "REST GET $endpoint -> ${response.status.value}")

            if (response.status == HttpStatusCode.Unauthorized) {
                throw SpotifyException(401, "Token expired or invalid")
            }
            if (response.status == HttpStatusCode.TooManyRequests) {
                val retryAfter = parseRetryAfterSeconds(response.headers["Retry-After"], attempt)
                if (failFastOn429 || retryAfter > MAX_IN_FLIGHT_RETRY_AFTER_SEC || attempt >= maxRetries - 1) {
                    log("W", "REST $endpoint -> 429, deferring cooldown (${retryAfter}s)")
                    throw SpotifyRateLimitedException(retryAfter)
                }
                log("W", "REST $endpoint -> 429, waiting ${retryAfter}s (attempt ${attempt + 1}/$maxRetries)")
                delay(retryAfter * 1000L + (150L..450L).random())
                continue
            }
            if (response.status.value == 408 || response.status.value in 500..599) {
                if (attempt < maxRetries - 1) {
                    log("W", "REST GET $endpoint -> ${response.status.value}, retrying (${attempt + 1}/$maxRetries)")
                    delay(transientBackoffMs(attempt))
                    continue
                }
                log("E", "REST $endpoint FAILED: ${response.status.value}")
                throw SpotifyException(response.status.value, "Spotify API error ${response.status.value}")
            }
            if (response.status.value !in 200..299) {
                // Vibra: keep only the HTTP status, never the body of an authenticated response.
                log("E", "REST $endpoint FAILED: ${response.status.value}")
                throw SpotifyException(response.status.value, "Spotify API error ${response.status.value}")
            }
            return response.body()
        }

        throw SpotifyRateLimitedException(MAX_IN_FLIGHT_RETRY_AFTER_SEC)
    }

    // Vibra: shared REST write helper with unified 401/429/5xx handling and zero sensitive body logging.
    private suspend fun authenticatedMutate(
        method: String,
        endpoint: String,
        jsonBody: JsonObject? = null,
        queryParams: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val token =
            accessToken ?: throw SpotifyException(401, "Not authenticated").also {
                log("E", "REST $method $endpoint — no token")
            }
        val maxRetries = 3
        for (attempt in 0 until maxRetries) {
            val response =
                try {
                    when (method) {
                        "PUT" ->
                            restClient.put(endpoint) {
                                header("Authorization", "Bearer $token")
                                clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                                queryParams.forEach { (k, v) -> parameter(k, v) }
                                if (jsonBody != null) {
                                    setBody(TextContent(jsonBody.toString(), ContentType.Application.Json.withParameter("charset", "UTF-8")))
                                }
                            }
                        "POST" ->
                            restClient.post(endpoint) {
                                header("Authorization", "Bearer $token")
                                clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                                queryParams.forEach { (k, v) -> parameter(k, v) }
                                if (jsonBody != null) {
                                    setBody(TextContent(jsonBody.toString(), ContentType.Application.Json.withParameter("charset", "UTF-8")))
                                }
                            }
                        "DELETE" ->
                            restClient.delete(endpoint) {
                                header("Authorization", "Bearer $token")
                                clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                                queryParams.forEach { (k, v) -> parameter(k, v) }
                                if (jsonBody != null) {
                                    setBody(TextContent(jsonBody.toString(), ContentType.Application.Json.withParameter("charset", "UTF-8")))
                                }
                            }
                        else -> error("Unsupported HTTP method: $method")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: java.io.IOException) {
                    // Only auto-retry idempotent methods (PUT/DELETE) on transport IO errors; let outbox retry POST cleanly.
                    if (method == "POST" || attempt >= maxRetries - 1) throw e
                    log("W", "REST $method $endpoint IO error (${e.javaClass.simpleName}), retrying (${attempt + 1}/$maxRetries)")
                    delay(transientBackoffMs(attempt))
                    continue
                }
            log("D", "REST $method $endpoint -> ${response.status.value}")
            if (response.status == HttpStatusCode.Unauthorized) {
                throw SpotifyException(401, "Token expired or invalid")
            }
            if (response.status == HttpStatusCode.TooManyRequests) {
                val retryAfter = parseRetryAfterSeconds(response.headers["Retry-After"], attempt)
                if (retryAfter > MAX_IN_FLIGHT_RETRY_AFTER_SEC || attempt >= maxRetries - 1) {
                    throw SpotifyRateLimitedException(retryAfter)
                }
                delay(retryAfter * 1000L + (150L..450L).random())
                continue
            }
            if ((response.status.value == 408 || response.status.value in 500..599) && method != "POST") {
                if (attempt < maxRetries - 1) {
                    delay(transientBackoffMs(attempt))
                    continue
                }
            }
            if (response.status.value !in 200..299) {
                log("E", "REST $method $endpoint FAILED: ${response.status.value}")
                throw SpotifyException(response.status.value, "Spotify API error ${response.status.value}")
            }
            return response
        }
        throw SpotifyRateLimitedException(MAX_IN_FLIGHT_RETRY_AFTER_SEC)
    }

    // ── GQL response converters ──────────────────────────────────────────

    private fun parseGqlImage(source: JsonObject): SpotifyImage? {
        val url = source.str("url") ?: return null
        return SpotifyImage(url = url, height = source.int("height"), width = source.int("width"))
    }

    private fun parseGqlImages(sources: JsonArray?): List<SpotifyImage> =
        sources?.mapNotNull { parseGqlImage(it.jsonObject) } ?: emptyList()

    private fun parseGqlSimpleArtist(artistObj: JsonObject): SpotifySimpleArtist? {
        val uri = artistObj.str("uri") ?: return null
        return SpotifySimpleArtist(
            id = uri.substringAfterLast(":"),
            name = artistObj.obj("profile")?.str("name") ?: "",
            uri = uri,
        )
    }

    /**
     * Parses the common track data structure shared across multiple GQL
     * operations (fetchPlaylist, fetchLibraryTracks, queryArtistOverview, etc.).
     *
     * @param albumOverride When non-null, used instead of the `albumOfTrack`
     *   field (needed for album-track responses where no albumOfTrack is present).
     * @param uriOverride When non-null, used as the track URI instead of
     *   reading it from [trackData]. Needed when the URI lives on a wrapper
     *   object (e.g. `track._uri`) rather than inside `track.data`.
     */
    private fun parseGqlTrack(
        trackData: JsonObject,
        albumOverride: SpotifySimpleAlbum? = null,
        uriOverride: String? = null,
    ): SpotifyTrack {
        val uri =
            uriOverride
                ?: trackData.str("uri")
                ?: trackData.str("_uri")
                ?: ""
        val trackId = uri.substringAfterLast(":")

        val artists =
            trackData.obj("artists")?.arr("items")?.mapNotNull { elem ->
                parseGqlSimpleArtist(elem.jsonObject)
            } ?: emptyList()

        val album =
            albumOverride ?: run {
                val albumData = trackData.obj("albumOfTrack")
                val albumUri = albumData?.str("uri") ?: ""
                val albumId = albumUri.substringAfterLast(":")
                SpotifySimpleAlbum(
                    id = albumId,
                    name = albumData?.str("name") ?: "",
                    images = parseGqlImages(albumData?.obj("coverArt")?.arr("sources")),
                    uri = albumUri.ifEmpty { null },
                )
            }

        val isrc =
            trackData.obj("externalIds")?.str("isrc")
                ?: trackData.obj("external_ids")?.str("isrc")
                ?: trackData.str("isrc")

        return SpotifyTrack(
            id = trackId,
            name = trackData.str("name") ?: "",
            artists = artists,
            album = album,
            durationMs = parseGqlTrackDurationMs(trackData),
            uri = uri.ifEmpty { null },
            externalIds = isrc?.takeIf { it.isNotBlank() }?.let { moe.rukamori.archivetune.spotify.models.SpotifyExternalIds(isrc = it) },
        )
    }

    /**
     * Extracts track duration in ms from GQL track payload.
     * Tries multiple keys because different operations may return duration
     * as nested (duration.totalMilliseconds) or flat (durationMs / duration_ms).
     */
    private fun parseGqlTrackDurationMs(trackData: JsonObject): Int {
        trackData.obj("duration")?.int("totalMilliseconds")?.let { if (it > 0) return it }
        trackData.int("durationMs")?.let { if (it > 0) return it }
        trackData.int("duration_ms")?.let { if (it > 0) return it }
        // Some APIs return duration in seconds
        trackData.int("duration")?.let { sec -> if (sec > 0) return sec * 1000 }
        return 0
    }

    /**
     * Flattens the nested `images.items[].sources[]` structure used by
     * playlists in the GQL response.
     */
    private fun parseGqlPlaylistImages(imagesObj: JsonObject?): List<SpotifyImage> =
        imagesObj?.arr("items")?.flatMap { imageGroup ->
            parseGqlImages(imageGroup.jsonObject.arr("sources"))
        } ?: emptyList()

    // ── User Profile (GQL with REST fallback) ──────────────────────────

    suspend fun me(): Result<SpotifyUser> =
        runCatchingCancellable {
            try {
                val response =
                    graphqlPost(
                        operationName = "profileAttributes",
                    )
                val profile =
                    response.obj("data")?.obj("me")?.obj("profile")
                        ?: throw SpotifyException(500, "Invalid profileAttributes response")

                val uri = profile.str("uri") ?: ""
                SpotifyUser(
                    id = uri.substringAfterLast(":"),
                    displayName = profile.str("name"),
                    email = null,
                    images = parseGqlImages(profile.obj("avatar")?.arr("sources")),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("W", "GQL me() failed, falling back to REST: ${e.message}")
                authenticatedGet<SpotifyUser>("me")
            }
        }

    // ── Playlists (GQL: libraryV3) ──────────────────────────────────────

    suspend fun myPlaylists(
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifyPlaylist>> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    putJsonArray("filters") { add("Playlists") }
                    put("order", null as String?)
                    put("textFilter", "")
                    putJsonArray("features") {
                        add("LIKED_SONGS")
                        add("YOUR_EPISODES_V2")
                        add("PRERELEASES")
                        add("EVENTS")
                    }
                    put("limit", limit)
                    put("offset", offset)
                    // Ask Spotify to return every leaf playlist regardless of folder
                    // nesting. Without flatten=true the response only contains root-
                    // level items: top-level playlists plus FolderResponseWrapper
                    // entries whose contents are never expanded — the parser below
                    // ignores non-PlaylistResponseWrapper items, so anything inside
                    // a folder would otherwise be invisible (issues #46, #78).
                    put("flatten", true)
                    putJsonArray("expandedFolders") {}
                    put("folderUri", null as String?)
                    put("includeFoldersWhenFlattening", false)
                }

            val response =
                graphqlPost(
                    operationName = "libraryV3",
                    variables = vars,
                )

            val libraryData =
                response.obj("data")?.obj("me")?.obj("libraryV3")
                    ?: throw SpotifyException(500, "Invalid libraryV3 response")

            val totalCount = libraryData.int("totalCount") ?: 0
            val pagingInfo = libraryData.obj("pagingInfo")

            val rawItems = libraryData.arr("items")
            val playlists =
                rawItems?.mapNotNull { itemElem ->
                    val wrapper = itemElem.jsonObject.obj("item") ?: return@mapNotNull null
                    if (wrapper.str("__typename") != "PlaylistResponseWrapper") return@mapNotNull null
                    parsePlaylistWrapper(wrapper)
                } ?: emptyList()

            SpotifyPaging(
                items = playlists,
                total = totalCount,
                limit = pagingInfo?.int("limit") ?: limit,
                offset = pagingInfo?.int("offset") ?: offset,
                rawCount = rawItems?.size ?: 0,
            )
        }

    // ── Library hierarchy (GQL: libraryV3, folders preserved) ───────────

    /**
     * Returns one level of the user's library tree. When [folderUri] is null the
     * response is the library root: top-level playlists plus folder containers.
     * When [folderUri] is set, Spotify treats that folder as the root and returns
     * its direct children (which may include sub-folders).
     *
     * Use this for UIs that want to mirror the user's folder organization. For a
     * flat list of every playlist regardless of nesting, use [myPlaylists].
     */
    suspend fun myLibraryNode(
        folderUri: String? = null,
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<moe.rukamori.archivetune.spotify.models.SpotifyLibraryItem>> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    putJsonArray("filters") { add("Playlists") }
                    put("order", null as String?)
                    put("textFilter", "")
                    putJsonArray("features") {
                        add("LIKED_SONGS")
                        add("YOUR_EPISODES_V2")
                        add("PRERELEASES")
                        add("EVENTS")
                    }
                    put("limit", limit)
                    put("offset", offset)
                    // flatten=false preserves folder boundaries; folderUri scopes
                    // the response to a single level (null = root).
                    put("flatten", false)
                    putJsonArray("expandedFolders") {}
                    if (folderUri != null) put("folderUri", folderUri) else put("folderUri", null as String?)
                    put("includeFoldersWhenFlattening", true)
                }

            val response =
                graphqlPost(
                    operationName = "libraryV3",
                    variables = vars,
                )

            val libraryData =
                response.obj("data")?.obj("me")?.obj("libraryV3")
                    ?: throw SpotifyException(500, "Invalid libraryV3 response")

            val totalCount = libraryData.int("totalCount") ?: 0
            val pagingInfo = libraryData.obj("pagingInfo")

            val rawItems = libraryData.arr("items").orEmpty()
            // Diagnostic: dump every wrapper's __typename so we can spot any
            // schema variation Spotify ships (the names have shifted historically).
            // Trim once we're confident the recognized set is stable.
            log("D", "myLibraryNode(folder=$folderUri): ${rawItems.size} raw items")
            val typeCounts = mutableMapOf<String, Int>()
            rawItems.forEach { itemElem ->
                val wrapper = itemElem.jsonObject.obj("item")
                val tn = wrapper?.str("__typename") ?: "<missing>"
                typeCounts[tn] = (typeCounts[tn] ?: 0) + 1
            }
            log("D", "myLibraryNode: typename counts = $typeCounts")

            val items =
                rawItems.mapNotNull { itemElem ->
                    val wrapper = itemElem.jsonObject.obj("item") ?: return@mapNotNull null
                    val typeName = wrapper.str("__typename") ?: ""
                    when {
                        typeName == "PlaylistResponseWrapper" || typeName.contains("Playlist", ignoreCase = true) -> {
                            parsePlaylistWrapper(wrapper)
                                ?.let {
                                    moe.rukamori.archivetune.spotify.models.SpotifyLibraryItem
                                        .Playlist(it)
                                }
                        }

                        typeName == "FolderResponseWrapper" || typeName.contains("Folder", ignoreCase = true) -> {
                            parseFolderWrapper(wrapper)
                                ?.let {
                                    moe.rukamori.archivetune.spotify.models.SpotifyLibraryItem
                                        .Folder(it)
                                }
                                ?: run {
                                    // Folder typename matched but parsing returned null —
                                    // likely a shape we don't know. Dump the keys so we
                                    // can update parseFolderWrapper.
                                    log(
                                        "W",
                                        "myLibraryNode: failed to parse folder wrapper, keys=${wrapper.keys}, dataKeys=${wrapper.obj(
                                            "data",
                                        )?.keys}",
                                    )
                                    null
                                }
                        }

                        else -> {
                            log("D", "myLibraryNode: skipping unknown __typename='$typeName'")
                            null
                        }
                    }
                }

            SpotifyPaging(
                items = items,
                total = totalCount,
                limit = pagingInfo?.int("limit") ?: limit,
                offset = pagingInfo?.int("offset") ?: offset,
                rawCount = rawItems.size,
            )
        }

    private fun parsePlaylistWrapper(wrapper: JsonObject): SpotifyPlaylist? {
        val data = wrapper.obj("data") ?: return null
        if (data.str("__typename") != "Playlist") return null
        val playlistUri = wrapper.str("_uri") ?: return null
        val playlistId = playlistUri.substringAfterLast(":")
        val ownerData = data.obj("ownerV2")?.obj("data")
        val ownerId = ownerData?.str("uri")?.substringAfterLast(":") ?: ownerData?.str("id") ?: ""
        val collaborative =
            data.bool("collaborative")
                ?: ((data.obj("members")?.arr("items")?.size ?: 0) > 1)
        val snapshotId =
            data.str("revisionId")
                ?: data.str("snapshotId")
                ?: wrapper.str("revisionId")
        return SpotifyPlaylist(
            id = playlistId,
            name = data.str("name") ?: "",
            description = data.str("description"),
            images = parseGqlPlaylistImages(data.obj("images")),
            owner =
                SpotifyPlaylistOwner(
                    id = ownerId,
                    displayName = ownerData?.str("name"),
                    uri = ownerData?.str("uri"),
                ),
            tracks = SpotifyPlaylistTracksRef(total = parsePlaylistTrackCount(data)),
            uri = playlistUri,
            collaborative = collaborative,
            snapshotId = snapshotId,
        )
    }

    private fun parsePlaylistTrackCount(data: JsonObject): Int? =
        data.obj("content")?.int("totalCount")
            ?: data.obj("contents")?.int("totalCount")
            ?: data.obj("tracks")?.int("totalCount")
            ?: data.obj("tracksV2")?.int("totalCount")
            ?: data.int("totalCount")
            ?: data.int("trackCount")
            ?: data.int("numTracks")

    private fun parseFolderWrapper(wrapper: JsonObject): moe.rukamori.archivetune.spotify.models.SpotifyLibraryFolder? {
        val uri = wrapper.str("_uri") ?: return null
        // Spotify has shipped this object under several shapes over time; the name
        // and child count have lived in `data` and at the root of the wrapper.
        // Try both so we don't break on a future field reshuffle.
        val name =
            wrapper.obj("data")?.str("name")
                ?: wrapper.str("name")
                ?: return null
        val total =
            wrapper.obj("data")?.int("totalLength")
                ?: wrapper.obj("data")?.int("numberOfItems")
                ?: wrapper.int("totalLength")
                ?: 0
        return moe.rukamori.archivetune.spotify.models.SpotifyLibraryFolder(
            uri = uri,
            name = name,
            totalChildren = total,
        )
    }

    // ── Library Artists (GQL: libraryV3 with Artists filter) ───────────

    suspend fun myArtists(
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifyArtist>> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    putJsonArray("filters") { add("Artists") }
                    put("order", null as String?)
                    put("textFilter", "")
                    putJsonArray("features") {
                        add("LIKED_SONGS")
                        add("YOUR_EPISODES_V2")
                        add("PRERELEASES")
                        add("EVENTS")
                    }
                    put("limit", limit)
                    put("offset", offset)
                    put("flatten", false)
                    putJsonArray("expandedFolders") {}
                    put("folderUri", null as String?)
                    put("includeFoldersWhenFlattening", true)
                }

            val response =
                graphqlPost(
                    operationName = "libraryV3",
                    variables = vars,
                )

            val libraryData =
                response.obj("data")?.obj("me")?.obj("libraryV3")
                    ?: throw SpotifyException(500, "Invalid libraryV3 response")

            val totalCount = libraryData.int("totalCount") ?: 0
            val pagingInfo = libraryData.obj("pagingInfo")

            val rawItems = libraryData.arr("items")
            val artists =
                rawItems?.mapNotNull { itemElem ->
                    val wrapper = itemElem.jsonObject.obj("item") ?: return@mapNotNull null
                    val typeName = wrapper.str("__typename") ?: ""
                    if (!typeName.contains("Artist", ignoreCase = true)) return@mapNotNull null
                    val data = wrapper.obj("data") ?: return@mapNotNull null

                    val artistUri = wrapper.str("_uri") ?: data.str("uri") ?: return@mapNotNull null
                    val artistId = artistUri.substringAfterLast(":")

                    val name =
                        data.obj("profile")?.str("name")
                            ?: data.str("name")
                            ?: return@mapNotNull null

                    val images =
                        data
                            .obj("visuals")
                            ?.obj("avatarImage")
                            ?.arr("sources")
                            ?.let { parseGqlImages(it) }
                            ?: emptyList()

                    SpotifyArtist(
                        id = artistId,
                        name = name,
                        images = images,
                        uri = artistUri,
                    )
                } ?: emptyList()

            SpotifyPaging(
                items = artists,
                total = totalCount,
                limit = pagingInfo?.int("limit") ?: limit,
                offset = pagingInfo?.int("offset") ?: offset,
                rawCount = rawItems?.size ?: 0,
            )
        }

    // ── Library Saved Albums (GQL: libraryV3 Albums filter + REST fallback) ─

    suspend fun myAlbums(
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifySavedAlbum>> =
        runCatchingCancellable {
            try {
                val vars =
                    buildJsonObject {
                        putJsonArray("filters") { add("Albums") }
                        put("order", null as String?)
                        put("textFilter", "")
                        putJsonArray("features") {
                            add("LIKED_SONGS")
                            add("YOUR_EPISODES_V2")
                            add("PRERELEASES")
                            add("EVENTS")
                        }
                        put("limit", limit)
                        put("offset", offset)
                        put("flatten", false)
                        putJsonArray("expandedFolders") {}
                        put("folderUri", null as String?)
                        put("includeFoldersWhenFlattening", true)
                    }
                val response =
                    graphqlPost(
                        operationName = "libraryV3",
                        variables = vars,
                    )
                val libraryData =
                    response.obj("data")?.obj("me")?.obj("libraryV3")
                        ?: throw SpotifyException(500, "Invalid libraryV3 albums response")
                val totalCount = libraryData.int("totalCount") ?: 0
                val pagingInfo = libraryData.obj("pagingInfo")
                val rawItems = libraryData.arr("items")
                val albums =
                    rawItems?.mapNotNull { itemElem ->
                        val itemObj = itemElem.jsonObject
                        val wrapper = itemObj.obj("item") ?: return@mapNotNull null
                        val typeName = wrapper.str("__typename") ?: ""
                        if (!typeName.contains("Album", ignoreCase = true)) return@mapNotNull null
                        val data = wrapper.obj("data") ?: return@mapNotNull null
                        val albumUri = wrapper.str("_uri") ?: data.str("uri") ?: return@mapNotNull null
                        val albumId = albumUri.substringAfterLast(":")
                        val name = data.str("name") ?: return@mapNotNull null
                        val artists =
                            data.obj("artists")?.arr("items")?.mapNotNull {
                                parseGqlSimpleArtist(it.jsonObject)
                            } ?: emptyList()
                        val images = parseGqlImages(data.obj("coverArt")?.arr("sources"))
                        val year =
                            data.obj("date")?.str("isoString")
                                ?: data.obj("date")?.int("year")?.toString()
                        val addedAt = itemObj.obj("addedAt")?.str("isoString") ?: itemObj.str("addedAt")
                        SpotifySavedAlbum(
                            addedAt = addedAt,
                            album =
                                SpotifyAlbum(
                                    id = albumId,
                                    name = name,
                                    albumType = data.str("type")?.lowercase(),
                                    artists = artists,
                                    images = images,
                                    releaseDate = year,
                                    uri = albumUri,
                                ),
                        )
                    } ?: emptyList()
                SpotifyPaging(
                    items = albums,
                    total = totalCount,
                    limit = pagingInfo?.int("limit") ?: limit,
                    offset = pagingInfo?.int("offset") ?: offset,
                    rawCount = rawItems?.size ?: 0,
                )
            } catch (e: SpotifyRateLimitedException) {
                throw e
            } catch (e: SpotifyException) {
                if (e.statusCode == 401) throw e
                log("W", "GQL myAlbums failed (${e.statusCode}), falling back to REST")
                val rest =
                    authenticatedGet<SpotifyPaging<SpotifySavedAlbum>>("me/albums") {
                        parameter("limit", limit)
                        parameter("offset", offset)
                    }
                rest.copy(rawCount = rest.items.size)
            }
        }

    // ── Playlist detail (GQL: fetchPlaylist) ────────────────────────────

    suspend fun playlist(playlistId: String): Result<SpotifyPlaylist> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("uri", "spotify:playlist:$playlistId")
                    put("offset", 0)
                    put("limit", 25)
                    put("enableWatchFeedEntrypoint", true)
                }

            val response =
                graphqlPost(
                    operationName = "fetchPlaylist",
                    variables = vars,
                )

            val playlist =
                response.obj("data")?.obj("playlistV2")
                    ?: throw SpotifyException(500, "Invalid fetchPlaylist response")

            val ownerData = playlist.obj("ownerV2")?.obj("data")
            val ownerUri = ownerData?.str("uri") ?: ""

            val images =
                playlist.obj("images")?.arr("items")?.firstOrNull()?.let {
                    parseGqlImages(it.jsonObject.arr("sources"))
                } ?: emptyList()

            SpotifyPlaylist(
                id = playlistId,
                name = playlist.str("name") ?: "",
                description = playlist.str("description"),
                images = images,
                owner =
                    SpotifyPlaylistOwner(
                        id = ownerUri.substringAfterLast(":"),
                        displayName = ownerData?.str("name"),
                        uri = ownerUri.ifEmpty { null },
                    ),
                tracks = SpotifyPlaylistTracksRef(total = parsePlaylistTrackCount(playlist)),
                collaborative = playlist.bool("collaborative") ?: ((playlist.obj("members")?.arr("items")?.size ?: 0) > 1),
                snapshotId = playlist.str("revisionId") ?: playlist.str("snapshotId"),
            )
        }

    suspend fun playlistTracks(
        playlistId: String,
        limit: Int = 100,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("uri", "spotify:playlist:$playlistId")
                    put("offset", offset)
                    put("limit", limit)
                    put("enableWatchFeedEntrypoint", false)
                }

            val response =
                graphqlPost(
                    operationName = "fetchPlaylist",
                    variables = vars,
                )

            val content =
                response.obj("data")?.obj("playlistV2")?.obj("content")
                    ?: throw SpotifyException(500, "No content in fetchPlaylist response")

            val rawItems = content.arr("items")
            val tracks =
                rawItems?.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val itemWrapper = obj.obj("itemV2") ?: return@mapNotNull null
                    val itemData = itemWrapper.obj("data") ?: return@mapNotNull null
                    val wrapperUri = itemWrapper.str("_uri") ?: itemWrapper.str("uri")
                    val uid = obj.str("uid") ?: itemWrapper.str("uid")
                    val addedAt = obj.obj("addedAt")?.str("isoString") ?: obj.str("addedAt")
                    val isLocal = itemData.str("__typename") == "LocalTrack" || wrapperUri?.startsWith("spotify:local:") == true
                    SpotifyPlaylistTrack(
                        addedAt = addedAt,
                        track = parseGqlTrack(itemData, uriOverride = wrapperUri).copy(isLocal = isLocal),
                        isLocal = isLocal,
                        uid = uid,
                    )
                } ?: emptyList()

            SpotifyPaging(
                items = tracks,
                total = content.int("totalCount") ?: 0,
                limit = limit,
                offset = offset,
                rawCount = rawItems?.size ?: 0,
            )
        }

    // ── Playlist Mutations (GQL) ──────────────────────────────────────

    /**
     * Adds tracks to a Spotify playlist via GQL mutation.
     * @param playlistId Playlist ID (without the `spotify:playlist:` prefix).
     * @param trackUris Full Spotify URIs, e.g. `["spotify:track:abc123"]`.
     */
    suspend fun addTracksToPlaylist(
        playlistId: String,
        trackUris: List<String>,
    ): Result<Unit> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("playlistUri", "spotify:playlist:$playlistId")
                    putJsonArray("playlistItemUris") {
                        trackUris.forEach { add(it) }
                    }
                    putJsonObject("newPosition") {
                        put("moveType", "BOTTOM_OF_PLAYLIST")
                        put("fromUid", JsonNull)
                    }
                }
            log("D", "addTracksToPlaylist: sending mutation for $playlistId with ${trackUris.size} tracks, vars=$vars")
            kotlinx.coroutines.withTimeout(20_000L) {
                graphqlPost(
                    operationName = "addToPlaylist",
                    variables = vars,
                )
            }
            log("D", "addTracksToPlaylist: added ${trackUris.size} tracks to $playlistId")
        }

    /**
     * Removes tracks from a Spotify playlist via GQL mutation.
     * Requires the playlist-scoped [uid] for each item
     * (returned by fetchPlaylist in each content item).
     */
    suspend fun removeTracksFromPlaylist(
        playlistId: String,
        items: List<PlaylistItemRef>,
    ): Result<Unit> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("playlistUri", "spotify:playlist:$playlistId")
                    putJsonArray("uids") {
                        items.forEach { item -> add(item.uid) }
                    }
                }
            graphqlPost(
                operationName = "removeFromPlaylist",
                variables = vars,
            )
            log("D", "removeTracksFromPlaylist: removed ${items.size} items from $playlistId")
        }

    /**
     * Moves items within a Spotify playlist via GQL mutation.
     * [uids] are playlist-scoped item identifiers returned by fetchPlaylist.
     * [beforeUid] is the uid of the item the moved items should be placed before,
     * or null to move to the end of the playlist.
     */
    suspend fun moveItemsInPlaylist(
        playlistId: String,
        uids: List<String>,
        beforeUid: String?,
    ): Result<Unit> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("playlistUri", "spotify:playlist:$playlistId")
                    putJsonArray("uids") {
                        uids.forEach { add(it) }
                    }
                    putJsonObject("newPosition") {
                        if (beforeUid != null) {
                            put("moveType", "BEFORE_UID")
                            put("fromUid", beforeUid)
                        } else {
                            put("moveType", "BOTTOM_OF_PLAYLIST")
                            put("fromUid", JsonNull)
                        }
                    }
                }
            graphqlPost(
                operationName = "moveItemsInPlaylist",
                variables = vars,
            )
            log("D", "moveItemsInPlaylist: moved ${uids.size} items (before=$beforeUid) in $playlistId")
        }

    /**
     * Renames a playlist and/or updates its description via GQL mutation.
     */
    suspend fun editPlaylistAttributes(
        playlistId: String,
        newName: String? = null,
        newDescription: String? = null,
    ): Result<Unit> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("playlistUri", "spotify:playlist:$playlistId")
                    if (newName != null) put("newName", newName)
                    if (newDescription != null) put("newDescription", newDescription)
                }
            graphqlPost(
                operationName = "editPlaylistAttributes",
                variables = vars,
            )
            log("D", "editPlaylistAttributes: updated $playlistId (name=$newName)")
        }

    /**
     * Reference to a specific item inside a playlist, needed for removal/reorder.
     */
    data class PlaylistItemRef(
        val uri: String,
        val uid: String,
    )

    // ── Liked Songs (GQL: fetchLibraryTracks) ───────────────────────────

    suspend fun likedSongs(
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifySavedTrack>> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("offset", offset)
                    put("limit", limit)
                }

            val response =
                graphqlPost(
                    operationName = "fetchLibraryTracks",
                    variables = vars,
                )

            val tracksData =
                response
                    .obj("data")
                    ?.obj("me")
                    ?.obj("library")
                    ?.obj("tracks")
                    ?: throw SpotifyException(500, "Invalid fetchLibraryTracks response")

            val rawItems = tracksData.arr("items")
            val savedTracks =
                rawItems?.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val trackWrapper = obj.obj("track") ?: return@mapNotNull null
                    val trackData = trackWrapper.obj("data") ?: return@mapNotNull null
                    val wrapperUri = trackWrapper.str("_uri") ?: trackWrapper.str("uri")
                    val addedAt = obj.obj("addedAt")?.str("isoString") ?: obj.str("addedAt")
                    val isLocal = trackData.str("__typename") == "LocalTrack" || wrapperUri?.startsWith("spotify:local:") == true
                    SpotifySavedTrack(
                        addedAt = addedAt,
                        track = parseGqlTrack(trackData, uriOverride = wrapperUri).copy(isLocal = isLocal),
                    )
                } ?: emptyList()

            SpotifyPaging(
                items = savedTracks,
                total = tracksData.int("totalCount") ?: 0,
                limit = limit,
                offset = offset,
                rawCount = rawItems?.size ?: 0,
            )
        }

    // ── Library Mutations (GQL: addToLibrary / removeFromLibrary) ──────

    /**
     * Saves tracks/albums/playlists to the user's Spotify library (like).
     * @param uris Full Spotify URIs, e.g. `["spotify:track:abc123"]`.
     */
    suspend fun addToLibrary(uris: List<String>): Result<Unit> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    putJsonArray("libraryItemUris") {
                        uris.forEach { add(it) }
                    }
                }
            graphqlPost(
                operationName = "addToLibrary",
                variables = vars,
            )
            log("D", "addToLibrary: added ${uris.size} items")
        }

    /**
     * Removes tracks/albums/playlists from the user's Spotify library (unlike).
     * @param uris Full Spotify URIs, e.g. `["spotify:track:abc123"]`.
     */
    suspend fun removeFromLibrary(uris: List<String>): Result<Unit> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    putJsonArray("libraryItemUris") {
                        uris.forEach { add(it) }
                    }
                }
            graphqlPost(
                operationName = "removeFromLibrary",
                variables = vars,
            )
            log("D", "removeFromLibrary: removed ${uris.size} items")
        }

    // ── Adaptive Bilateral Write Transport (Feb 2026 REST + Classic REST + Verified Pathfinder GQL) ─

    private fun isEndpointShapeMismatch(statusCode: Int): Boolean =
        statusCode == 400 || statusCode == 404 || statusCode == 405

    private suspend fun mutateClassicLibraryRest(
        method: String,
        uris: List<String>,
    ) {
        val tracks = mutableListOf<String>()
        val albums = mutableListOf<String>()
        val artists = mutableListOf<String>()
        val playlists = mutableListOf<String>()
        for (uri in uris) {
            val parts = uri.split(':')
            if (parts.size < 3 || parts[0] != "spotify") continue
            when (parts[1]) {
                "track" -> tracks += parts[2]
                "album" -> albums += parts[2]
                "artist" -> artists += parts[2]
                "playlist" -> playlists += parts[2]
            }
        }
        if (tracks.isNotEmpty()) {
            authenticatedMutate(method, "me/tracks", queryParams = mapOf("ids" to tracks.joinToString(",")))
        }
        if (albums.isNotEmpty()) {
            authenticatedMutate(method, "me/albums", queryParams = mapOf("ids" to albums.joinToString(",")))
        }
        if (artists.isNotEmpty()) {
            authenticatedMutate(
                method,
                "me/following",
                queryParams = mapOf("type" to "artist", "ids" to artists.joinToString(",")),
            )
        }
        for (plId in playlists) {
            authenticatedMutate(method, "playlists/$plId/followers")
        }
    }

    suspend fun saveToLibraryAdaptive(uris: List<String>): Result<Unit> =
        runCatchingCancellable {
            if (uris.isEmpty()) return@runCatchingCancellable
            for (batch in uris.distinct().chunked(LIBRARY_BATCH_LIMIT)) {
                val body = buildJsonObject { putJsonArray("uris") { batch.forEach { add(it) } } }
                try {
                    authenticatedMutate("PUT", "me/library", body)
                } catch (e: SpotifyRateLimitedException) {
                    throw e
                } catch (e: SpotifyException) {
                    if (e.statusCode == 401) throw e
                    if (isEndpointShapeMismatch(e.statusCode)) {
                        try {
                            mutateClassicLibraryRest("PUT", batch)
                            continue
                        } catch (fallbackErr: SpotifyRateLimitedException) {
                            throw fallbackErr
                        } catch (fallbackErr: SpotifyException) {
                            if (fallbackErr.statusCode == 401 || !SpotifyHashProvider.hasVerifiedHash("addToLibrary")) {
                                throw fallbackErr
                            }
                            addToLibrary(batch).getOrThrow()
                            continue
                        }
                    }
                    if (!SpotifyHashProvider.hasVerifiedHash("addToLibrary")) throw e
                    addToLibrary(batch).getOrThrow()
                }
            }
        }

    suspend fun removeFromLibraryAdaptive(uris: List<String>): Result<Unit> =
        runCatchingCancellable {
            if (uris.isEmpty()) return@runCatchingCancellable
            for (batch in uris.distinct().chunked(LIBRARY_BATCH_LIMIT)) {
                val body = buildJsonObject { putJsonArray("uris") { batch.forEach { add(it) } } }
                try {
                    authenticatedMutate("DELETE", "me/library", body)
                } catch (e: SpotifyRateLimitedException) {
                    throw e
                } catch (e: SpotifyException) {
                    if (e.statusCode == 401) throw e
                    if (isEndpointShapeMismatch(e.statusCode)) {
                        try {
                            mutateClassicLibraryRest("DELETE", batch)
                            continue
                        } catch (fallbackErr: SpotifyRateLimitedException) {
                            throw fallbackErr
                        } catch (fallbackErr: SpotifyException) {
                            if (fallbackErr.statusCode == 401 || !SpotifyHashProvider.hasVerifiedHash("removeFromLibrary")) {
                                throw fallbackErr
                            }
                            removeFromLibrary(batch).getOrThrow()
                            continue
                        }
                    }
                    if (!SpotifyHashProvider.hasVerifiedHash("removeFromLibrary")) throw e
                    removeFromLibrary(batch).getOrThrow()
                }
            }
        }

    suspend fun createPlaylistAdaptive(
        name: String,
        description: String = "",
        isPublic: Boolean = false,
    ): Result<SpotifyPlaylist> =
        runCatchingCancellable {
            val body =
                buildJsonObject {
                    put("name", name)
                    put("description", description)
                    put("public", isPublic)
                }
            val response =
                try {
                    authenticatedMutate("POST", "me/playlists", body)
                } catch (e: SpotifyRateLimitedException) {
                    throw e
                } catch (e: SpotifyException) {
                    if (e.statusCode == 401 || !isEndpointShapeMismatch(e.statusCode)) throw e
                    val userId = me().getOrNull()?.id?.takeIf { it.isNotBlank() } ?: throw e
                    val encodedUser = java.net.URLEncoder.encode(userId, "UTF-8")
                    authenticatedMutate("POST", "users/$encodedUser/playlists", body)
                }
            val parsed = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val id = parsed.str("id") ?: throw SpotifyException(500, "Missing id in createPlaylist response")
            SpotifyPlaylist(
                id = id,
                name = parsed.str("name") ?: name,
                description = parsed.str("description"),
                uri = parsed.str("uri") ?: "spotify:playlist:$id",
                public = parsed.bool("public"),
                collaborative = parsed.bool("collaborative") ?: false,
                snapshotId = parsed.str("snapshot_id"),
            )
        }

    suspend fun renamePlaylistAdaptive(
        playlistId: String,
        newName: String,
    ): Result<Unit> =
        runCatchingCancellable {
            val body = buildJsonObject { put("name", newName) }
            try {
                authenticatedMutate("PUT", "playlists/$playlistId", body)
            } catch (e: SpotifyRateLimitedException) {
                throw e
            } catch (e: SpotifyException) {
                if (e.statusCode == 401 || !SpotifyHashProvider.hasVerifiedHash("editPlaylistAttributes")) throw e
                editPlaylistAttributes(playlistId = playlistId, newName = newName).getOrThrow()
            }
        }

    private suspend fun extractSnapshotId(response: HttpResponse): String? =
        runCatchingCancellable {
            val text = response.bodyAsText()
            if (text.isBlank()) null else json.parseToJsonElement(text).jsonObject.str("snapshot_id")
        }.getOrNull()

    suspend fun addTracksToPlaylistAdaptive(
        playlistId: String,
        trackUris: List<String>,
    ): Result<String?> =
        runCatchingCancellable {
            if (trackUris.isEmpty()) return@runCatchingCancellable null
            var latestSnapshot: String? = null
            for (batch in trackUris.chunked(100)) {
                val body = buildJsonObject { putJsonArray("uris") { batch.forEach { add(it) } } }
                try {
                    val response = authenticatedMutate("POST", "playlists/$playlistId/items", body)
                    latestSnapshot = extractSnapshotId(response) ?: latestSnapshot
                } catch (e: SpotifyRateLimitedException) {
                    throw e
                } catch (e: SpotifyException) {
                    if (e.statusCode == 401) throw e
                    if (isEndpointShapeMismatch(e.statusCode)) {
                        try {
                            val fallbackResp = authenticatedMutate("POST", "playlists/$playlistId/tracks", body)
                            latestSnapshot = extractSnapshotId(fallbackResp) ?: latestSnapshot
                            continue
                        } catch (fallbackErr: SpotifyRateLimitedException) {
                            throw fallbackErr
                        } catch (fallbackErr: SpotifyException) {
                            if (fallbackErr.statusCode == 401 || !SpotifyHashProvider.hasVerifiedHash("addToPlaylist")) {
                                throw fallbackErr
                            }
                            addTracksToPlaylist(playlistId, batch).getOrThrow()
                            continue
                        }
                    }
                    if (!SpotifyHashProvider.hasVerifiedHash("addToPlaylist")) throw e
                    addTracksToPlaylist(playlistId, batch).getOrThrow()
                }
            }
            latestSnapshot
        }

    suspend fun removeTracksFromPlaylistAdaptive(
        playlistId: String,
        items: List<PlaylistItemRef>,
        snapshotId: String? = null,
    ): Result<String?> =
        runCatchingCancellable {
            if (items.isEmpty()) return@runCatchingCancellable snapshotId
            if (SpotifyHashProvider.hasVerifiedHash("removeFromPlaylist") && items.all { it.uid.isNotBlank() }) {
                val gqlResult = removeTracksFromPlaylist(playlistId, items)
                if (gqlResult.isSuccess) return@runCatchingCancellable null
                val err = gqlResult.exceptionOrNull()
                if (err is SpotifyRateLimitedException || (err as? SpotifyException)?.statusCode == 401) throw err
            }
            var latestSnapshot = snapshotId
            for (batch in items.chunked(100)) {
                val itemsBody =
                    buildJsonObject {
                        putJsonArray("items") {
                            batch.forEach { ref ->
                                add(buildJsonObject { put("uri", ref.uri) })
                            }
                        }
                        if (!latestSnapshot.isNullOrBlank()) put("snapshot_id", latestSnapshot)
                    }
                val response =
                    try {
                        authenticatedMutate("DELETE", "playlists/$playlistId/items", itemsBody)
                    } catch (e: SpotifyRateLimitedException) {
                        throw e
                    } catch (e: SpotifyException) {
                        if (e.statusCode == 401 || !isEndpointShapeMismatch(e.statusCode)) throw e
                        val legacyBody =
                            buildJsonObject {
                                putJsonArray("tracks") {
                                    batch.forEach { ref ->
                                        add(buildJsonObject { put("uri", ref.uri) })
                                    }
                                }
                                if (!latestSnapshot.isNullOrBlank()) put("snapshot_id", latestSnapshot)
                            }
                        authenticatedMutate("DELETE", "playlists/$playlistId/tracks", legacyBody)
                    }
                latestSnapshot = extractSnapshotId(response) ?: latestSnapshot
            }
            latestSnapshot
        }

    suspend fun moveItemsInPlaylistAdaptive(
        playlistId: String,
        uids: List<String>,
        beforeUid: String?,
        rangeStart: Int? = null,
        insertBefore: Int? = null,
        snapshotId: String? = null,
    ): Result<String?> =
        runCatchingCancellable {
            if (SpotifyHashProvider.hasVerifiedHash("moveItemsInPlaylist") && uids.isNotEmpty() && uids.all { it.isNotBlank() }) {
                val gqlResult = moveItemsInPlaylist(playlistId, uids, beforeUid)
                if (gqlResult.isSuccess) return@runCatchingCancellable null
                val err = gqlResult.exceptionOrNull()
                if (err is SpotifyRateLimitedException || (err as? SpotifyException)?.statusCode == 401) throw err
            }
            if (rangeStart != null && insertBefore != null) {
                val body =
                    buildJsonObject {
                        put("range_start", rangeStart)
                        put("insert_before", insertBefore)
                        put("range_length", uids.size.coerceAtLeast(1))
                        if (!snapshotId.isNullOrBlank()) put("snapshot_id", snapshotId)
                    }
                val response =
                    try {
                        authenticatedMutate("PUT", "playlists/$playlistId/items", body)
                    } catch (e: SpotifyRateLimitedException) {
                        throw e
                    } catch (e: SpotifyException) {
                        if (e.statusCode == 401 || !isEndpointShapeMismatch(e.statusCode)) throw e
                        authenticatedMutate("PUT", "playlists/$playlistId/tracks", body)
                    }
                extractSnapshotId(response)
            } else {
                throw SpotifyException(412, "No verified moveItemsInPlaylist hash or range indices available")
            }
        }

    // ── Recently Played (REST — last 50 plays with exact played_at) ─────

    suspend fun recentlyPlayed(
        limit: Int = 50,
        beforeMs: Long? = null,
    ): Result<moe.rukamori.archivetune.spotify.models.SpotifyRecentlyPlayedResponse> =
        runCatchingCancellable {
            authenticatedGet("me/player/recently-played", failFastOn429 = true) {
                parameter("limit", limit.coerceIn(1, 50))
                beforeMs?.let { parameter("before", it) }
            }
        }

    suspend fun tracksByIds(ids: List<String>): Result<List<SpotifyTrack>> =
        runCatchingCancellable {
            val clean = ids.filter { it.isNotBlank() }.distinct().take(50)
            if (clean.isEmpty()) return@runCatchingCancellable emptyList()
            authenticatedGet<moe.rukamori.archivetune.spotify.models.SpotifyTracksBatchResponse>(
                endpoint = "tracks",
                failFastOn429 = true,
            ) {
                parameter("ids", clean.joinToString(","))
            }.tracks.filterNotNull()
        }

    /**
     * Internal Web Player fallback for top artists (`spclient.wg.spotify.com/user-profile-view/v3`),
     * used when `api.spotify.com/v1/me/top/artists` rejects web-player tokens with 403.
     */
    suspend fun spclientProfileTopArtists(
        userId: String,
        limit: Int = 50,
    ): Result<List<SpotifyArtist>> =
        runCatchingCancellable {
            val token =
                accessToken ?: throw SpotifyException(401, "Not authenticated")
            val encodedUser = java.net.URLEncoder.encode(userId.trim(), "UTF-8")
            val url =
                "https://spclient.wg.spotify.com/user-profile-view/v3/profile/$encodedUser" +
                    "?playlist_limit=0&artist_limit=${limit.coerceIn(1, 50)}&episode_limit=0&market=from_token"
            val response =
                gqlClient.get(url) {
                    header("Authorization", "Bearer $token")
                    clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                }
            log("D", "SPCLIENT profile top artists -> ${response.status.value}")
            if (response.status == HttpStatusCode.Unauthorized) {
                throw SpotifyException(401, "Token expired or invalid")
            }
            if (response.status == HttpStatusCode.TooManyRequests) {
                val retryAfter = response.headers["Retry-After"]?.toLongOrNull()?.coerceAtLeast(1L) ?: 10L
                throw SpotifyRateLimitedException(retryAfter)
            }
            if (response.status.value !in 200..299) {
                throw SpotifyException(response.status.value, "Spotify spclient profile error ${response.status.value}")
            }
            val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val artistsArr = root.arr("recently_played_artists") ?: JsonArray(emptyList())
            artistsArr.mapNotNull { elem ->
                val obj = elem.jsonObject
                val uri = obj.str("uri").orEmpty()
                val id = uri.removePrefix("spotify:artist:").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val imageUrl = obj.str("image_url")?.takeIf { it.isNotBlank() }
                SpotifyArtist(
                    id = id,
                    name = name,
                    images = imageUrl?.let { listOf(SpotifyImage(url = it)) } ?: emptyList(),
                    uri = uri,
                )
            }
        }

    /**
     * Internal Web Player fallback for recently played (`spclient.wg.spotify.com/recently-played/v3`),
     * returning track/context URIs with `last_played_time` epoch seconds.
     */
    suspend fun spclientRecentlyPlayed(
        userId: String,
        limit: Int = 50,
    ): Result<List<moe.rukamori.archivetune.spotify.models.SpotifySpclientRecentItem>> =
        runCatchingCancellable {
            val token =
                accessToken ?: throw SpotifyException(401, "Not authenticated")
            val encodedUser = java.net.URLEncoder.encode(userId.trim(), "UTF-8")
            val url =
                "https://spclient.wg.spotify.com/recently-played/v3/user/$encodedUser/recently-played" +
                    "?limit=${limit.coerceIn(1, 50)}&filter=default,collection-new-episodes"
            val response =
                gqlClient.get(url) {
                    header("Authorization", "Bearer $token")
                    clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                }
            log("D", "SPCLIENT recently-played -> ${response.status.value}")
            if (response.status == HttpStatusCode.Unauthorized) {
                throw SpotifyException(401, "Token expired or invalid")
            }
            if (response.status == HttpStatusCode.TooManyRequests) {
                val retryAfter = response.headers["Retry-After"]?.toLongOrNull()?.coerceAtLeast(1L) ?: 10L
                throw SpotifyRateLimitedException(retryAfter)
            }
            if (response.status.value !in 200..299) {
                throw SpotifyException(response.status.value, "Spotify spclient recently-played error ${response.status.value}")
            }
            val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val contexts = root.arr("playContexts") ?: JsonArray(emptyList())
            contexts.mapNotNull { elem ->
                val obj = elem.jsonObject
                val uri = obj.str("uri")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val playedSec =
                    obj["lastPlayedTime"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: obj["last_played_time"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return@mapNotNull null
                moe.rukamori.archivetune.spotify.models.SpotifySpclientRecentItem(
                    uri = uri,
                    lastPlayedTimeSec = playedSec,
                )
            }
        }

    // ── Radio / Autoplay Queue (spclient inspiredby-mix + radio-apollo fallback) ──

    /**
     * Fetches Spotify's algorithmic Song Radio / Autoplay queue for [seedTrackUri]
     * (e.g. `"spotify:track:..."`).
     *
     * Primary route: `inspiredby-mix/v2/seed_to_playlist` -> fetches the generated radio playlist
     * via Pathfinder GQL `fetchPlaylist`.
     * Fallback route: `radio-apollo/v3/stations` -> resolves track IDs via batch `tracksByIds`.
     */
    suspend fun spclientRadioTracks(
        seedTrackUri: String,
        limit: Int = 25,
    ): Result<List<SpotifyTrack>> =
        runCatchingCancellable {
            val token = accessToken ?: throw SpotifyException(401, "Not authenticated")
            val normalizedUri =
                if (seedTrackUri.startsWith("spotify:")) seedTrackUri else "spotify:track:$seedTrackUri"
            val encodedUri = java.net.URLEncoder.encode(normalizedUri, "UTF-8")

            // Route 1: inspiredby-mix seed_to_playlist -> GQL playlistTracks
            val mixUrl =
                "https://spclient.wg.spotify.com/inspiredby-mix/v2/seed_to_playlist/$encodedUri?response-format=json"
            val mixResp =
                gqlClient.get(mixUrl) {
                    header("Authorization", "Bearer $token")
                    clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                }
            if (mixResp.status == HttpStatusCode.Unauthorized) {
                throw SpotifyException(401, "Token expired or invalid")
            }
            if (mixResp.status == HttpStatusCode.TooManyRequests) {
                val retryAfter = (mixResp.headers["Retry-After"]?.toLongOrNull() ?: 5L).coerceAtLeast(1L)
                throw SpotifyRateLimitedException(retryAfter)
            }
            if (mixResp.status.value in 200..299) {
                val radioPlaylistId = parseRadioPlaylistId(mixResp.bodyAsText())
                if (!radioPlaylistId.isNullOrBlank()) {
                    val tracks =
                        playlistTracks(playlistId = radioPlaylistId, limit = limit.coerceIn(1, 50), offset = 0)
                            .getOrNull()
                            ?.items
                            ?.mapNotNull { it.track?.takeUnless(SpotifyTrack::isLocal) }
                            .orEmpty()
                    if (tracks.isNotEmpty()) return@runCatchingCancellable tracks
                }
            }

            // Route 2: radio-apollo station tracks -> batch tracksByIds
            val apolloUrl =
                "https://spclient.wg.spotify.com/radio-apollo/v3/stations/$encodedUri?count=${limit.coerceIn(1, 50)}&autoplay=true"
            val apolloResp =
                gqlClient.get(apolloUrl) {
                    header("Authorization", "Bearer $token")
                    clientToken?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                }
            if (apolloResp.status == HttpStatusCode.Unauthorized) {
                throw SpotifyException(401, "Token expired or invalid")
            }
            if (apolloResp.status == HttpStatusCode.TooManyRequests) {
                val retryAfter = (apolloResp.headers["Retry-After"]?.toLongOrNull() ?: 5L).coerceAtLeast(1L)
                throw SpotifyRateLimitedException(retryAfter)
            }
            if (apolloResp.status.value !in 200..299) {
                throw SpotifyException(apolloResp.status.value, "spclient radio error ${apolloResp.status.value}")
            }
            val trackIds = parseRadioApolloTrackIds(apolloResp.bodyAsText()).take(limit.coerceIn(1, 50))
            if (trackIds.isEmpty()) return@runCatchingCancellable emptyList()
            tracksByIds(trackIds).getOrThrow()
        }

    fun parseRadioPlaylistId(jsonText: String): String? =
        runCatchingCancellable {
            val root = json.parseToJsonElement(jsonText).jsonObject
            val mediaItems = root.arr("mediaItems")
            mediaItems
                ?.asSequence()
                ?.mapNotNull { it.jsonObject.str("uri") }
                ?.firstOrNull { it.startsWith("spotify:playlist:") }
                ?.substringAfterLast(":")
                ?: root.str("uri")?.takeIf { it.startsWith("spotify:playlist:") }?.substringAfterLast(":")
        }.getOrNull()

    fun parseRadioApolloTrackIds(jsonText: String): List<String> =
        runCatchingCancellable {
            val root = json.parseToJsonElement(jsonText).jsonObject
            val tracks = root.arr("tracks") ?: JsonArray(emptyList())
            tracks
                .mapNotNull { elem ->
                    val uri = elem.jsonObject.str("uri") ?: return@mapNotNull null
                    if (uri.startsWith("spotify:track:")) uri.substringAfterLast(":").takeIf { it.isNotBlank() } else null
                }.distinct()
        }.getOrDefault(emptyList())

    // ── Top Tracks (REST fallback — no GQL equivalent) ──────────────────

    suspend fun topTracks(
        timeRange: String = "medium_term",
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifyTrack>> =
        runCatchingCancellable {
            authenticatedGet("me/top/tracks", failFastOn429 = true) {
                parameter("time_range", timeRange)
                parameter("limit", limit)
                parameter("offset", offset)
            }
        }

    // ── Top Artists (REST fallback — no GQL equivalent) ─────────────────

    suspend fun topArtists(
        timeRange: String = "medium_term",
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifyArtist>> =
        runCatchingCancellable {
            authenticatedGet("me/top/artists", failFastOn429 = true) {
                parameter("time_range", timeRange)
                parameter("limit", limit)
                parameter("offset", offset)
            }
        }

    // ── Recommendations (REST fallback — no GQL equivalent) ─────────────

    suspend fun recommendations(
        seedTrackIds: List<String> = emptyList(),
        seedArtistIds: List<String> = emptyList(),
        seedGenres: List<String> = emptyList(),
        limit: Int = 50,
    ): Result<SpotifyRecommendations> =
        runCatchingCancellable {
            authenticatedGet("recommendations") {
                if (seedTrackIds.isNotEmpty()) parameter("seed_tracks", seedTrackIds.joinToString(","))
                if (seedArtistIds.isNotEmpty()) parameter("seed_artists", seedArtistIds.joinToString(","))
                if (seedGenres.isNotEmpty()) parameter("seed_genres", seedGenres.joinToString(","))
                parameter("limit", limit)
            }
        }

    // ── Search (GQL: searchDesktop) ─────────────────────────────────────

    suspend fun search(
        query: String,
        types: List<String> = listOf("track"),
        limit: Int = 20,
        offset: Int = 0,
    ): Result<SpotifySearchResult> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("searchTerm", query)
                    put("offset", offset)
                    put("limit", limit)
                    put("numberOfTopResults", 5)
                    put("includeAudiobooks", false)
                    put("includeArtistHasConcertsField", false)
                    put("includePreReleases", false)
                    put("includeLocalConcertsField", false)
                    put("includeAuthors", false)
                }

            val response =
                graphqlPost(
                    operationName = "searchDesktop",
                    variables = vars,
                )

            val searchData =
                response.obj("data")?.obj("searchV2")
                    ?: throw SpotifyException(500, "Invalid searchDesktop response")

            val tracksSection = searchData.obj("tracksV2")
            val trackItems =
                tracksSection?.arr("items")?.mapNotNull { elem ->
                    val itemWrapper = elem.jsonObject.obj("item") ?: return@mapNotNull null
                    if (itemWrapper.str("__typename") != "TrackResponseWrapper") return@mapNotNull null
                    val data = itemWrapper.obj("data") ?: return@mapNotNull null
                    if (data.str("__typename") != "Track") return@mapNotNull null
                    val wrapperUri = itemWrapper.str("_uri") ?: itemWrapper.str("uri")
                    parseGqlTrack(data, uriOverride = wrapperUri)
                } ?: emptyList()

            val albumsSection = searchData.obj("albumsV2")
            val albumItems =
                albumsSection?.arr("items")?.mapNotNull { elem ->
                    val wrapper = elem.jsonObject
                    if (wrapper.str("__typename") != "AlbumResponseWrapper") return@mapNotNull null
                    val data = wrapper.obj("data") ?: return@mapNotNull null
                    if (data.str("__typename") != "Album") return@mapNotNull null
                    parseGqlSearchAlbum(data)
                } ?: emptyList()

            val artistsSection = searchData.obj("artists")
            val artistItems =
                artistsSection?.arr("items")?.mapNotNull { elem ->
                    val wrapper = elem.jsonObject
                    if (wrapper.str("__typename") != "ArtistResponseWrapper") return@mapNotNull null
                    val data = wrapper.obj("data") ?: return@mapNotNull null
                    if (data.str("__typename") != "Artist") return@mapNotNull null
                    parseGqlSearchArtist(data)
                } ?: emptyList()

            val playlistsSection = searchData.obj("playlists")
            val playlistItems =
                playlistsSection?.arr("items")?.mapNotNull { elem ->
                    val wrapper = elem.jsonObject
                    if (wrapper.str("__typename") != "PlaylistResponseWrapper") return@mapNotNull null
                    val data = wrapper.obj("data") ?: return@mapNotNull null
                    if (data.str("__typename") != "Playlist") return@mapNotNull null
                    parseGqlSearchPlaylist(data)
                } ?: emptyList()

            SpotifySearchResult(
                tracks =
                    SpotifyPaging(
                        items = trackItems,
                        total = tracksSection?.int("totalCount") ?: 0,
                        limit = limit,
                        offset = offset,
                    ),
                albums =
                    if (albumItems.isNotEmpty()) {
                        SpotifyPaging(items = albumItems, total = albumsSection?.int("totalCount") ?: 0, limit = limit, offset = offset)
                    } else {
                        null
                    },
                artists =
                    if (artistItems.isNotEmpty()) {
                        SpotifyPaging(items = artistItems, total = artistsSection?.int("totalCount") ?: 0, limit = limit, offset = offset)
                    } else {
                        null
                    },
                playlists =
                    if (playlistItems.isNotEmpty()) {
                        SpotifyPaging(
                            items = playlistItems,
                            total = playlistsSection?.int("totalCount") ?: 0,
                            limit = limit,
                            offset = offset,
                        )
                    } else {
                        null
                    },
            )
        }

    private fun parseGqlSearchAlbum(data: JsonObject): SpotifyAlbum {
        val uri = data.str("uri") ?: ""
        return SpotifyAlbum(
            id = uri.substringAfterLast(":"),
            name = data.str("name") ?: "",
            albumType = data.str("type")?.lowercase(),
            artists =
                data.obj("artists")?.arr("items")?.mapNotNull {
                    parseGqlSimpleArtist(it.jsonObject)
                } ?: emptyList(),
            images = parseGqlImages(data.obj("coverArt")?.arr("sources")),
            releaseDate = data.obj("date")?.int("year")?.toString(),
            uri = uri.ifEmpty { null },
        )
    }

    private fun parseGqlSearchArtist(data: JsonObject): SpotifyArtist {
        val uri = data.str("uri") ?: ""
        return SpotifyArtist(
            id = uri.substringAfterLast(":"),
            name = data.obj("profile")?.str("name") ?: "",
            images = parseGqlImages(data.obj("visuals")?.obj("avatarImage")?.arr("sources")),
            uri = uri.ifEmpty { null },
        )
    }

    private fun parseGqlSearchPlaylist(data: JsonObject): SpotifyPlaylist {
        val uri = data.str("uri") ?: ""
        val ownerData = data.obj("ownerV2")?.obj("data")
        val ownerUri = ownerData?.str("uri") ?: ""

        return SpotifyPlaylist(
            id = uri.substringAfterLast(":"),
            name = data.str("name") ?: "",
            description = data.str("description"),
            images = parseGqlPlaylistImages(data.obj("images")),
            owner =
                SpotifyPlaylistOwner(
                    id = ownerUri.substringAfterLast(":"),
                    displayName = ownerData?.str("name"),
                    uri = ownerUri.ifEmpty { null },
                ),
            uri = uri.ifEmpty { null },
        )
    }

    // ── Browse: New Releases (GQL: queryWhatsNewFeed) ───────────────────

    suspend fun newReleases(
        limit: Int = 20,
        offset: Int = 0,
    ): Result<NewReleasesResponse> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("offset", offset)
                    put("limit", limit)
                    put("onlyUnPlayedItems", false)
                    putJsonArray("includedContentTypes") { add("ALBUM") }
                }

            val response =
                graphqlPost(
                    operationName = "queryWhatsNewFeed",
                    variables = vars,
                )

            val feedData =
                response.obj("data")?.obj("whatsNewFeedItems")
                    ?: throw SpotifyException(500, "Invalid queryWhatsNewFeed response")

            val pagingInfo = feedData.obj("pagingInfo")

            val albums =
                feedData.arr("items")?.mapNotNull { elem ->
                    val content = elem.jsonObject.obj("content") ?: return@mapNotNull null
                    if (content.str("__typename") != "AlbumResponseWrapper") return@mapNotNull null
                    val data = content.obj("data") ?: return@mapNotNull null
                    if (data.str("__typename") != "Album") return@mapNotNull null

                    val uri = data.str("uri") ?: return@mapNotNull null
                    SpotifyAlbum(
                        id = uri.substringAfterLast(":"),
                        name = data.str("name") ?: "",
                        albumType = data.str("albumType")?.lowercase(),
                        artists =
                            data.obj("artists")?.arr("items")?.mapNotNull {
                                parseGqlSimpleArtist(it.jsonObject)
                            } ?: emptyList(),
                        images = parseGqlImages(data.obj("coverArt")?.arr("sources")),
                        releaseDate = data.obj("date")?.str("isoString"),
                        uri = uri,
                    )
                } ?: emptyList()

            NewReleasesResponse(
                albums =
                    SpotifyPaging(
                        items = albums,
                        total = feedData.int("totalCount") ?: 0,
                        limit = pagingInfo?.int("limit") ?: limit,
                        offset = pagingInfo?.int("offset") ?: offset,
                    ),
            )
        }

    // ── Home feed (GQL: home) ──────────────────────────────────────────
    //
    // Returns the fully personalized Spotify home: Daily Mix, Discover Weekly,
    // Release Radar, "Jump back in", "More like <artist>", daylist, etc.
    // Shape matches open.spotify.com landing page, one request for ~21 sections.

    suspend fun home(
        sectionItemsLimit: Int = 10,
        timeZone: String =
            java.util.TimeZone
                .getDefault()
                .id,
    ): Result<moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed> =
        runCatchingCancellable {
            log("D", "spotifyHome: GQL home() request — timeZone=$timeZone limit=$sectionItemsLimit")
            val vars =
                buildJsonObject {
                    put("homeEndUserIntegration", "INTEGRATION_WEB_PLAYER")
                    put("timeZone", timeZone)
                    put("sp_t", "")
                    put("facet", "")
                    put("sectionItemsLimit", sectionItemsLimit)
                    put("includeEpisodeContentRatingsV2", false)
                }

            val response =
                graphqlPost(
                    operationName = "home",
                    variables = vars,
                )

            parseHomeFeedJson(response)
        }

    // Vibra: extracted for deterministic parser unit tests and clean HTML stripping / cover selection.
    fun parseHomeFeedJson(response: JsonObject): moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed {
        val homeData =
            response.obj("data")?.obj("home")
                ?: run {
                    log("E", "spotifyHome: GQL response has no data.home — keys=${response.obj("data")?.keys}")
                    throw SpotifyException(500, "Invalid home response")
                }

        val greeting = homeData.obj("greeting")?.str("transformedLabel")
        log("D", "spotifyHome: GQL home() OK greeting='$greeting'")

        val sectionElements =
            homeData
                .obj("sectionContainer")
                ?.obj("sections")
                ?.arr("items")
                ?: run {
                    log("W", "spotifyHome: no sectionContainer.sections.items in response")
                    return moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed(
                        greeting = greeting,
                        sections = emptyList(),
                    )
                }

        log("D", "spotifyHome: parsing ${sectionElements.size} raw sections")
        val sections =
            sectionElements.mapNotNull { elem ->
                runCatchingCancellable { parseHomeSection(elem.jsonObject) }.getOrNull()
            }
        log("D", "spotifyHome: parsed ${sections.size}/${sectionElements.size} sections successfully")

        return moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed(
            greeting = greeting,
            sections = sections,
        )
    }

    private fun parseHomeSection(sectionObj: JsonObject): moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedSection? {
        val sectionData = sectionObj.obj("data") ?: return null
        val typename = sectionData.str("__typename") ?: return null
        val titleObj = sectionData.obj("title")
        val title =
            titleObj?.str("transformedLabel")
                ?: titleObj?.str("translatedBaseText")
                ?: titleObj?.str("text")

        val sectionItems = sectionObj.obj("sectionItems")
        val totalCount = sectionItems?.int("totalCount") ?: 0
        val itemElements = sectionItems?.arr("items") ?: return null

        val items =
            itemElements.mapNotNull { itemElem ->
                runCatchingCancellable { parseHomeItem(itemElem.jsonObject) }.getOrNull()
            }

        if (items.isEmpty()) return null

        return moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedSection(
            sectionUri = sectionObj.str("uri") ?: "",
            title = title?.takeIf { it.isNotBlank() },
            typename = typename,
            totalCount = totalCount,
            items = items,
        )
    }

    private fun parseHomeItem(itemObj: JsonObject): moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem? {
        val content = itemObj.obj("content") ?: return null
        val wrapper = content.str("__typename") ?: return null
        val data = content.obj("data") ?: return null
        // Vibra: ignore NotFound / RestrictedContent / GenericError wrappers inside home shelves.
        val dataTypename = data.str("__typename")
        if (dataTypename == "NotFound" || dataTypename == "RestrictedContent" || dataTypename == "GenericError") return null

        return when (wrapper) {
            "PlaylistResponseWrapper" -> parseHomePlaylist(data)
            "AlbumResponseWrapper" -> parseHomeAlbum(data)
            "ArtistResponseWrapper" -> parseHomeArtist(data)
            else -> null
        }
    }

    private fun pickBestHomeImageUrl(sources: JsonArray?): String? {
        if (sources == null || sources.isEmpty()) return null
        val parsed =
            sources.mapNotNull { elem ->
                val obj = runCatchingCancellable { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                val url = obj.str("url")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                url to (obj.int("width") ?: 0)
            }
        if (parsed.isEmpty()) return null
        return parsed.firstOrNull { it.second in 300..640 }?.first
            ?: parsed.maxByOrNull { it.second }?.first
            ?: parsed.first().first
    }

    private fun stripHtmlTags(raw: String?): String? =
        raw
            ?.replace(HOME_HTML_TAG_REGEX, "")
            ?.replace("&amp;", "&")
            ?.replace("&quot;", "\"")
            ?.replace("&#x27;", "'")
            ?.replace("&#39;", "'")
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    private val HOME_HTML_TAG_REGEX = Regex("<[^>]+>")

    private fun parseHomePlaylist(data: JsonObject): moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Playlist? {
        val uri = data.str("uri")?.takeIf { it.isNotBlank() } ?: return null
        val id = uri.substringAfterLast(":").takeIf { it.isNotBlank() } ?: return null
        val name = data.str("name")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val imageItem =
            data
                .obj("images")
                ?.arr("items")
                ?.firstOrNull()
                ?.jsonObject
        val imageUrl = pickBestHomeImageUrl(imageItem?.arr("sources"))
        val colorHex = imageItem?.obj("extractedColors")?.obj("colorDark")?.str("hex")
        val madeFor =
            data
                .arr("attributes")
                ?.firstOrNull { it.jsonObject.str("key") == "madeFor.username" }
                ?.jsonObject
                ?.str("value")

        return moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Playlist(
            uri = uri,
            id = id,
            name = name,
            description = stripHtmlTags(data.str("description")),
            format = data.str("format"),
            totalCount = data.obj("content")?.int("totalCount") ?: 0,
            imageUrl = imageUrl,
            extractedColorHex = colorHex,
            ownerName = data.obj("ownerV2")?.obj("data")?.str("name"),
            madeForUsername = madeFor,
        )
    }

    private fun parseHomeAlbum(data: JsonObject): moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Album? {
        val uri = data.str("uri")?.takeIf { it.isNotBlank() } ?: return null
        val id = uri.substringAfterLast(":").takeIf { it.isNotBlank() } ?: return null
        val name = data.str("name")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val artists =
            data.obj("artists")?.arr("items")?.mapNotNull {
                parseGqlSimpleArtist(it.jsonObject)
            } ?: emptyList()
        val imageUrl = pickBestHomeImageUrl(data.obj("coverArt")?.arr("sources"))

        return moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Album(
            uri = uri,
            id = id,
            name = name,
            albumType = data.str("type")?.lowercase(),
            artists = artists,
            imageUrl = imageUrl,
        )
    }

    private fun parseHomeArtist(data: JsonObject): moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Artist? {
        val uri = data.str("uri")?.takeIf { it.isNotBlank() } ?: return null
        val id = uri.substringAfterLast(":").takeIf { it.isNotBlank() } ?: return null
        val profile = data.obj("profile")
        val name = profile?.str("name")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val imageUrl = pickBestHomeImageUrl(data.obj("visuals")?.obj("avatarImage")?.arr("sources"))
        return moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Artist(
            uri = uri,
            id = id,
            name = name,
            imageUrl = imageUrl,
        )
    }

    // ── Albums (GQL: getAlbum) ──────────────────────────────────────────

    suspend fun album(albumId: String): Result<SpotifyAlbum> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("uri", "spotify:album:$albumId")
                    put("locale", "")
                    put("offset", 0)
                    put("limit", 50)
                }

            val response =
                graphqlPost(
                    operationName = "getAlbum",
                    variables = vars,
                )

            val albumData =
                response.obj("data")?.obj("albumUnion")
                    ?: throw SpotifyException(500, "Invalid getAlbum response")

            val artists =
                albumData.obj("artists")?.arr("items")?.mapNotNull {
                    parseGqlSimpleArtist(it.jsonObject)
                } ?: emptyList()

            val albumImages = parseGqlImages(albumData.obj("coverArt")?.arr("sources"))

            val albumSimple =
                SpotifySimpleAlbum(
                    id = albumId,
                    name = albumData.str("name") ?: "",
                    images = albumImages,
                    releaseDate = albumData.obj("date")?.str("isoString"),
                    albumType = albumData.str("type")?.lowercase(),
                    artists = artists,
                    uri = "spotify:album:$albumId",
                )

            val tracksData = albumData.obj("tracksV2")
            val trackItems =
                tracksData?.arr("items")?.mapNotNull { elem ->
                    val trackObj = elem.jsonObject.obj("track") ?: return@mapNotNull null
                    parseGqlTrack(trackObj, albumOverride = albumSimple)
                } ?: emptyList()

            SpotifyAlbum(
                id = albumId,
                name = albumData.str("name") ?: "",
                albumType = albumData.str("type")?.lowercase(),
                artists = artists,
                images = albumImages,
                releaseDate = albumData.obj("date")?.str("isoString"),
                totalTracks = tracksData?.int("totalCount") ?: 0,
                tracks = SpotifyPaging(items = trackItems, total = tracksData?.int("totalCount") ?: 0),
                uri = "spotify:album:$albumId",
            )
        }

    // ── Artists (GQL: queryArtistOverview) ───────────────────────────────

    suspend fun artist(artistId: String): Result<SpotifyArtist> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("uri", "spotify:artist:$artistId")
                    put("locale", "")
                }

            val response =
                graphqlPost(
                    operationName = "queryArtistOverview",
                    variables = vars,
                )

            val artistData =
                response.obj("data")?.obj("artistUnion")
                    ?: throw SpotifyException(500, "Invalid queryArtistOverview response")

            SpotifyArtist(
                id = artistId,
                name = artistData.obj("profile")?.str("name") ?: "",
                images = parseGqlImages(artistData.obj("visuals")?.obj("avatarImage")?.arr("sources")),
                uri = "spotify:artist:$artistId",
            )
        }

    suspend fun artistTopTracks(
        artistId: String,
        market: String = "US",
    ): Result<ArtistTopTracksResponse> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("uri", "spotify:artist:$artistId")
                    put("locale", "")
                }

            val response =
                graphqlPost(
                    operationName = "queryArtistOverview",
                    variables = vars,
                )

            val artistData =
                response.obj("data")?.obj("artistUnion")
                    ?: throw SpotifyException(500, "Invalid queryArtistOverview response")

            val topTracksItems =
                artistData
                    .obj("discography")
                    ?.obj("topTracks")
                    ?.arr("items") ?: JsonArray(emptyList())

            val tracks =
                topTracksItems.mapNotNull { elem ->
                    val trackObj = elem.jsonObject.obj("track") ?: return@mapNotNull null
                    parseGqlTrack(trackObj)
                }

            ArtistTopTracksResponse(tracks = tracks)
        }

    /**
     * Extracts artist albums & singles from the existing GQL `queryArtistOverview` endpoint
     * (reuses the same persisted-query hash without requiring an additional GQL operation).
     */
    suspend fun artistDiscography(artistId: String): Result<List<SpotifySimpleAlbum>> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("uri", "spotify:artist:$artistId")
                    put("locale", "")
                }

            val response =
                graphqlPost(
                    operationName = "queryArtistOverview",
                    variables = vars,
                )

            val artistData =
                response.obj("data")?.obj("artistUnion")
                    ?: throw SpotifyException(500, "Invalid queryArtistOverview response")

            val artistName = artistData.obj("profile")?.str("name").orEmpty()
            val primaryArtist =
                SpotifySimpleArtist(
                    id = artistId,
                    name = artistName,
                    uri = "spotify:artist:$artistId",
                )
            val discography = artistData.obj("discography") ?: return@runCatchingCancellable emptyList()

            val results = LinkedHashMap<String, SpotifySimpleAlbum>()
            fun collectBucket(bucketKey: String, defaultType: String) {
                val items = discography.obj(bucketKey)?.arr("items") ?: return
                for (entry in items) {
                    val entryObj = entry.jsonObject
                    val releases = entryObj.obj("releases")?.arr("items")
                    val candidateObjects =
                        if (releases != null) {
                            releases.map { it.jsonObject }
                        } else {
                            listOf(entryObj)
                        }
                    for (rel in candidateObjects) {
                        val id =
                            rel.str("id")
                                ?: rel.str("uri")?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
                                ?: continue
                        val name = rel.str("name")?.takeIf { it.isNotBlank() } ?: continue
                        val images = parseGqlImages(rel.obj("coverArt")?.arr("sources"))
                        val dateObj = rel.obj("date")
                        val releaseDate =
                            dateObj?.str("isoString")
                                ?: dateObj?.int("year")?.toString()
                        val rawType = rel.str("type")?.lowercase() ?: defaultType
                        if (!results.containsKey(id)) {
                            results[id] =
                                SpotifySimpleAlbum(
                                    id = id,
                                    name = name,
                                    images = images,
                                    releaseDate = releaseDate,
                                    albumType = rawType,
                                    artists = listOf(primaryArtist),
                                    uri = "spotify:album:$id",
                                )
                        }
                    }
                }
            }

            collectBucket("albums", "album")
            collectBucket("popularReleasesAlbums", "album")
            collectBucket("singles", "single")
            collectBucket("compilations", "compilation")

            results.values.toList()
        }

    /**
     * Extracts related artists from the GQL queryArtistOverview endpoint.
     * This avoids the rate-limited REST /related-artists endpoint entirely.
     */
    suspend fun artistRelatedArtists(artistId: String): Result<List<SpotifyArtist>> =
        runCatchingCancellable {
            val vars =
                buildJsonObject {
                    put("uri", "spotify:artist:$artistId")
                    put("locale", "")
                }

            val response =
                graphqlPost(
                    operationName = "queryArtistOverview",
                    variables = vars,
                )

            val artistData =
                response.obj("data")?.obj("artistUnion")
                    ?: throw SpotifyException(500, "Invalid queryArtistOverview response")

            val relatedItems =
                artistData
                    .obj("relatedContent")
                    ?.obj("relatedArtists")
                    ?.arr("items")
                    ?: JsonArray(emptyList())

            relatedItems.mapNotNull { elem ->
                val uri = elem.jsonObject.str("uri") ?: return@mapNotNull null
                val id = uri.substringAfterLast(":")
                val name = elem.jsonObject.obj("profile")?.str("name") ?: return@mapNotNull null
                val images =
                    parseGqlImages(
                        elem.jsonObject
                            .obj("visuals")
                            ?.obj("avatarImage")
                            ?.arr("sources"),
                    )
                SpotifyArtist(id = id, name = name, images = images, uri = uri)
            }
        }

    // ── Related Artists (REST fallback) ─────────────────────────────────

    suspend fun relatedArtists(artistId: String): Result<RelatedArtistsResponse> =
        runCatchingCancellable {
            authenticatedGet("artists/$artistId/related-artists")
        }

    fun isAuthenticated(): Boolean = accessToken != null
}

@kotlinx.serialization.Serializable
data class ArtistTopTracksResponse(
    val tracks: List<SpotifyTrack> = emptyList(),
)

@kotlinx.serialization.Serializable
data class RelatedArtistsResponse(
    val artists: List<SpotifyArtist> = emptyList(),
)

@kotlinx.serialization.Serializable
data class NewReleasesResponse(
    val albums: SpotifyPaging<SpotifyAlbum>? = null,
)
