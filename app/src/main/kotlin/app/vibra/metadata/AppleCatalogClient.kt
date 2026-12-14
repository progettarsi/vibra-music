/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata

import app.vibra.canvas.AppleArtistArtParser
import app.vibra.canvas.AppleMotionProvider
import app.vibra.canvas.AppleTokenSource
import app.vibra.canvas.CanvasConfig
import app.vibra.canvas.CanvasHttp
import app.vibra.canvas.CanvasMatcher
import app.vibra.canvas.OkHttpCanvasHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import javax.inject.Inject
import javax.inject.Singleton

data class AppleAlbumSummary(
    val appleAlbumId: String,
    val title: String,
    val artistName: String,
    val year: Int?,
    val releaseDate: String?,
    val albumType: String, // ALBUM | EP | SINGLE
    val coverUrl: String?,
    val explicit: Boolean,
    val trackCount: Int,
)

data class AppleAlbumTrack(
    val appleTrackId: String,
    val trackNumber: Int,
    val discNumber: Int,
    val title: String,
    val artistName: String,
    val durationMs: Long,
    val explicit: Boolean,
    val isrc: String? = null,
)

data class AppleAlbumDetail(
    val summary: AppleAlbumSummary,
    val tracks: List<AppleAlbumTrack>,
    val motionUrl: String? = null,
    val motionFallbackUrl: String? = null,
    val motionPortraitUrl: String? = null,
)

data class AppleAlbumEnrichment(
    val appleAlbumId: String?,
    val coverUrl: String,
    val motionUrl: String? = null,
    val motionFallbackUrl: String? = null,
    val motionPortraitUrl: String? = null,
)

/**
 * Login-free Apple Music / iTunes catalog client powering:
 * - High-resolution album cover + optional motion lookup (AMP API + iTunes fallback)
 * - Artist discography discovery for albums missing on YouTube Music
 * - Album search & full tracklist loading for hybrid albums (`hybrid:apple:<id>`)
 */
@Singleton
class AppleCatalogClient internal constructor(
    private val http: CanvasHttp,
    private val tokens: AppleTokenSource,
    private val storefront: String,
) {
    @Inject
    constructor() : this(
        http = OkHttpCanvasHttp,
        tokens = CanvasConfig.appleTokenSource(),
        storefront = AppleMotionProvider.defaultStorefront(),
    )

    suspend fun lookupAlbumEnrichment(
        albumTitle: String,
        artistName: String,
        includeMotion: Boolean = false,
    ): AppleAlbumEnrichment? =
        withContext(Dispatchers.IO) {
            if (albumTitle.isBlank() || artistName.isBlank()) return@withContext null

            // Prefer AMP API when available (yields both HD artwork and editorialVideo in one call).
            val ampToken = runCatchingCancellable { tokens.token() }.getOrNull()
            if (ampToken != null) {
                val ampHit = searchAmpAlbumEnrichment(albumTitle, artistName, ampToken, includeMotion)
                if (ampHit != null) return@withContext ampHit
            }

            // Fallback: iTunes public Search API (no JWT needed).
            val candidates = searchItunesAlbums("$artistName $albumTitle", limit = 8)
            val best =
                candidates.firstOrNull { candidate ->
                    !AppleMotionProvider.isCompilation(candidate.title) &&
                        MetadataNormalization.artistsMatchSafely(artistName, candidate.artistName) &&
                        MetadataNormalization.titlesMatchSafely(albumTitle, candidate.title)
                } ?: return@withContext null
            val cover = best.coverUrl ?: return@withContext null
            AppleAlbumEnrichment(
                appleAlbumId = best.appleAlbumId,
                coverUrl = cover,
            )
        }

    suspend fun resolveAppleArtistId(
        artistName: String,
        catalogueTitles: Collection<String>,
    ): Long? =
        withContext(Dispatchers.IO) {
            if (artistName.isBlank()) return@withContext null
            val searchUrl =
                "https://itunes.apple.com/search".toHttpUrl().newBuilder()
                    .addQueryParameter("term", artistName)
                    .addQueryParameter("entity", "musicArtist")
                    .addQueryParameter("limit", "5")
                    .build().toString()
            val body = runCatchingCancellable {
                val resp = http.get(searchUrl, baseHeaders())
                if (resp.isSuccessful) resp.body else null
            }.getOrNull() ?: return@withContext null

            val expectedKey = AppleArtistArtParser.matchKey(artistName)
            val candidates = AppleArtistArtParser.parseSearchCandidates(body, expectedKey)
            if (candidates.isEmpty()) return@withContext null
            val expectedTitleKeys = AppleArtistArtParser.titleKeys(catalogueTitles)
            if (expectedTitleKeys.isEmpty()) return@withContext candidates.first().first

            for ((candidateId, _) in candidates) {
                val lookupUrl =
                    "https://itunes.apple.com/lookup".toHttpUrl().newBuilder()
                        .addQueryParameter("id", candidateId.toString())
                        .addQueryParameter("entity", "song")
                        .addQueryParameter("limit", "100")
                        .build().toString()
                val lookupBody = runCatchingCancellable {
                    val resp = http.get(lookupUrl, baseHeaders())
                    if (resp.isSuccessful) resp.body else null
                }.getOrNull() ?: continue
                if (AppleArtistArtParser.lookupSharesTitles(lookupBody, expectedTitleKeys)) {
                    return@withContext candidateId
                }
            }
            null
        }

    suspend fun fetchArtistDiscography(
        artistName: String,
        catalogueTitles: Collection<String>,
        knownAppleArtistId: Long? = null,
    ): Pair<Long?, List<AppleAlbumSummary>> =
        withContext(Dispatchers.IO) {
            val appleId = knownAppleArtistId ?: resolveAppleArtistId(artistName, catalogueTitles)
                ?: return@withContext null to emptyList()
            val url =
                "https://itunes.apple.com/lookup".toHttpUrl().newBuilder()
                    .addQueryParameter("id", appleId.toString())
                    .addQueryParameter("entity", "album")
                    .addQueryParameter("limit", "60")
                    .build().toString()
            val body = runCatchingCancellable {
                val resp = http.get(url, baseHeaders())
                if (resp.isSuccessful) resp.body else null
            }.getOrNull() ?: return@withContext appleId to emptyList()
            appleId to parseItunesAlbums(body)
        }

    suspend fun searchAlbums(
        query: String,
        limit: Int = 8,
    ): List<AppleAlbumSummary> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()
            searchItunesAlbums(query, limit)
        }

    suspend fun fetchAlbumWithTracks(appleAlbumId: String): AppleAlbumDetail? =
        withContext(Dispatchers.IO) {
            if (appleAlbumId.isBlank()) return@withContext null
            val url =
                "https://itunes.apple.com/lookup".toHttpUrl().newBuilder()
                    .addQueryParameter("id", appleAlbumId)
                    .addQueryParameter("entity", "song")
                    .addQueryParameter("limit", "200")
                    .build().toString()
            val body = runCatchingCancellable {
                val resp = http.get(url, baseHeaders())
                if (resp.isSuccessful) resp.body else null
            }.getOrNull() ?: return@withContext null
            parseItunesAlbumDetail(appleAlbumId, body)
        }

    private suspend fun searchAmpAlbumEnrichment(
        albumTitle: String,
        artistName: String,
        token: String,
        includeMotion: Boolean,
    ): AppleAlbumEnrichment? {
        val term =
            buildString {
                if (!albumTitle.contains(artistName, ignoreCase = true)) append(artistName).append(' ')
                append(albumTitle)
            }
        val url =
            "$AMP/$storefront/search".toHttpUrl().newBuilder()
                .addQueryParameter("term", term)
                .addQueryParameter("types", "albums")
                .addQueryParameter("limit", "8")
                .apply { if (includeMotion) addQueryParameter("extend", "editorialVideo") }
                .build().toString()
        val resp = runCatchingCancellable { http.get(url, ampHeaders(token)) }.getOrNull() ?: return null
        if (resp.code == 401) {
            tokens.reject(token)
            return null
        }
        if (!resp.isSuccessful) return null
        val respBody = resp.body ?: return null

        val data = runCatching {
            JSON.parseToJsonElement(respBody).jsonObject["results"]?.jsonObject
                ?.get("albums")?.jsonObject?.get("data")?.jsonArray
        }.getOrNull() ?: return null

        for (element in data) {
            val album = element as? JsonObject ?: continue
            val attrs = album["attributes"] as? JsonObject ?: continue
            val name = attrs.str("name") ?: continue
            val artist = attrs.str("artistName") ?: continue
            if (AppleMotionProvider.isCompilation(name)) continue
            if (!CanvasMatcher.acceptsAlbum(albumTitle, listOf(artistName), name, artist)) continue
            val artworkUrl = resolveAmpArtworkUrl(attrs["artwork"] as? JsonObject, ARTWORK_SIZE) ?: continue
            val motion = if (includeMotion) AppleMotionProvider.motionOf(attrs["editorialVideo"] as? JsonObject) else null
            val id = album.str("id")?.takeUnless { it.startsWith("pl.") }
            return AppleAlbumEnrichment(
                appleAlbumId = id,
                coverUrl = artworkUrl,
                motionUrl = motion?.primary,
                motionFallbackUrl = motion?.alternate,
                motionPortraitUrl = motion?.portrait,
            )
        }
        return null
    }

    private suspend fun searchItunesAlbums(
        query: String,
        limit: Int,
    ): List<AppleAlbumSummary> {
        val url =
            "https://itunes.apple.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("term", query)
                .addQueryParameter("entity", "album")
                .addQueryParameter("limit", limit.coerceIn(1, 25).toString())
                .build().toString()
        val body = runCatchingCancellable {
            val resp = http.get(url, baseHeaders())
            if (resp.isSuccessful) resp.body else null
        }.getOrNull() ?: return emptyList()
        return parseItunesAlbums(body)
    }

    private fun baseHeaders() = mapOf("User-Agent" to CanvasConfig.USER_AGENT)

    private fun ampHeaders(token: String) =
        mapOf(
            "Authorization" to "Bearer $token",
            "Origin" to "https://music.apple.com",
            "Referer" to "https://music.apple.com/",
            "User-Agent" to CanvasConfig.USER_AGENT,
        )

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Result.failure(t)
        }

    companion object {
        private const val AMP = "https://amp-api.music.apple.com/v1/catalog"
        private const val ARTWORK_SIZE = 1000
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
        private val ITUNES_ARTWORK_DIM = Regex("""/\d+x\d+[a-z]*\.(jpg|jpeg|png|webp)$""", RegexOption.IGNORE_CASE)

        internal fun upscaleItunesArtwork(url: String?, size: Int = ARTWORK_SIZE): String? {
            if (url.isNullOrBlank()) return null
            return ITUNES_ARTWORK_DIM.replace(url, "/${size}x${size}bb.jpg")
        }

        internal fun resolveAmpArtworkUrl(artwork: JsonObject?, size: Int = ARTWORK_SIZE): String? {
            val template = artwork?.str("url")?.takeIf { it.isNotBlank() } ?: return null
            return template
                .replace("{w}", size.toString())
                .replace("{h}", size.toString())
                .replace("{f}", "jpg")
                .replace("{c}", "bb")
        }

        internal fun parseItunesAlbums(body: String): List<AppleAlbumSummary> {
            val results = runCatching {
                JSON.parseToJsonElement(body).jsonObject["results"]?.jsonArray
            }.getOrNull() ?: return emptyList()
            return results.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val wrapper = obj.str("wrapperType")
                if (wrapper != null && wrapper != "collection") return@mapNotNull null
                val collectionType = obj.str("collectionType")
                if (collectionType != null && !collectionType.equals("Album", ignoreCase = true)) {
                    return@mapNotNull null
                }
                val id = obj["collectionId"]?.jsonPrimitive?.longOrNull?.toString() ?: return@mapNotNull null
                val rawTitle = obj.str("collectionName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val artist = obj.str("artistName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val releaseDate = obj.str("releaseDate")
                val year = releaseDate?.take(4)?.toIntOrNull()
                val trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0
                val explicit = obj.str("collectionExplicitness").equals("explicit", ignoreCase = true)
                val albumType = classifyAlbumType(rawTitle, trackCount)
                val cleanTitle = stripAppleReleaseTypeSuffix(rawTitle)
                val cover = upscaleItunesArtwork(obj.str("artworkUrl100") ?: obj.str("artworkUrl60"))
                AppleAlbumSummary(
                    appleAlbumId = id,
                    title = cleanTitle,
                    artistName = artist,
                    year = year,
                    releaseDate = releaseDate,
                    albumType = albumType,
                    coverUrl = cover,
                    explicit = explicit,
                    trackCount = trackCount,
                )
            }
        }

        internal fun parseItunesAlbumDetail(
            expectedAlbumId: String,
            body: String,
        ): AppleAlbumDetail? {
            val results = runCatching {
                JSON.parseToJsonElement(body).jsonObject["results"]?.jsonArray
            }.getOrNull() ?: return null

            var summary: AppleAlbumSummary? = null
            val tracks = mutableListOf<AppleAlbumTrack>()

            for (elem in results) {
                val obj = elem as? JsonObject ?: continue
                when (obj.str("wrapperType")) {
                    "collection" -> {
                        val id = obj["collectionId"]?.jsonPrimitive?.longOrNull?.toString() ?: expectedAlbumId
                        val rawTitle = obj.str("collectionName") ?: continue
                        val artist = obj.str("artistName") ?: continue
                        val releaseDate = obj.str("releaseDate")
                        val trackCount = obj["trackCount"]?.jsonPrimitive?.intOrNull ?: 0
                        summary =
                            AppleAlbumSummary(
                                appleAlbumId = id,
                                title = stripAppleReleaseTypeSuffix(rawTitle),
                                artistName = artist,
                                year = releaseDate?.take(4)?.toIntOrNull(),
                                releaseDate = releaseDate,
                                albumType = classifyAlbumType(rawTitle, trackCount),
                                coverUrl = upscaleItunesArtwork(obj.str("artworkUrl100") ?: obj.str("artworkUrl60")),
                                explicit = obj.str("collectionExplicitness").equals("explicit", ignoreCase = true),
                                trackCount = trackCount,
                            )
                    }
                    "track" -> {
                        val kind = obj.str("kind")
                        if (kind != null && kind != "song" && kind != "music-video") continue
                        val isStreamable = obj["isStreamable"]?.jsonPrimitive?.booleanOrNull ?: true
                        if (!isStreamable) continue
                        val trackId = obj["trackId"]?.jsonPrimitive?.longOrNull?.toString() ?: continue
                        val title = obj.str("trackName")?.takeIf { it.isNotBlank() } ?: continue
                        val artist = obj.str("artistName")?.takeIf { it.isNotBlank() } ?: summary?.artistName.orEmpty()
                        val trackNumber = obj["trackNumber"]?.jsonPrimitive?.intOrNull ?: (tracks.size + 1)
                        val discNumber = obj["discNumber"]?.jsonPrimitive?.intOrNull ?: 1
                        val durationMs = obj["trackTimeMillis"]?.jsonPrimitive?.longOrNull ?: 0L
                        val explicit = obj.str("trackExplicitness").equals("explicit", ignoreCase = true)
                        tracks +=
                            AppleAlbumTrack(
                                appleTrackId = trackId,
                                trackNumber = trackNumber,
                                discNumber = discNumber,
                                title = title,
                                artistName = artist,
                                durationMs = durationMs,
                                explicit = explicit,
                            )
                    }
                }
            }

            val resolvedSummary = summary ?: return null
            if (tracks.isEmpty()) return null
            val sortedTracks = tracks.sortedWith(compareBy<AppleAlbumTrack> { it.discNumber }.thenBy { it.trackNumber })
            return AppleAlbumDetail(
                summary = resolvedSummary.copy(trackCount = sortedTracks.size),
                tracks = sortedTracks,
            )
        }

        private fun classifyAlbumType(rawTitle: String, trackCount: Int): String =
            when {
                rawTitle.endsWith(" - Single", ignoreCase = true) -> "SINGLE"
                rawTitle.endsWith(" - EP", ignoreCase = true) -> "EP"
                trackCount in 1..2 -> "SINGLE"
                trackCount in 3..6 -> "EP"
                else -> "ALBUM"
            }

        private fun stripAppleReleaseTypeSuffix(rawTitle: String): String =
            rawTitle
                .replace(Regex("""\s*-\s*(?:Single|EP)$""", RegexOption.IGNORE_CASE), "")
                .trim()

        private fun JsonObject.str(key: String): String? =
            (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
    }
}
