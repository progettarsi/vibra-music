/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

internal data class M8tecPayload(
    val squareUrl: String?,
    val tallUrl: String?,
    val artist: String?,
    val album: String?,
)

/**
 * Apple Music animated artwork (square 1:1 + tall 3:4 HLS) via `https://artwork.m8tec.top`.
 * Verified live schema:
 * `GET /api/v1/artwork/search?artist=<artist>&album=<album>&title=<title>`
 * -> `{"url":"...m3u8","url_tall":"...m3u8","artist":"...","album":"...","isCached":true}`
 */
class M8tecMotionProvider(
    private val http: CanvasHttp,
    private val searchUrl: String = SEARCH_URL,
) : AnimatedArtworkProvider, AlbumMotionProvider {
    override val source = CanvasSource.M8TEC
    override val providerId = "m8tec_apple"
    override val supportedFormats = setOf(CanvasFormat.APPLE_TALL, CanvasFormat.APPLE_SQUARE)

    override suspend fun find(
        query: CanvasQuery,
        normalized: NormalizedArtworkQuery,
    ): CanvasCandidate? {
        if (!normalized.isIdentifiable) return null
        val url =
            searchUrl.toHttpUrl().newBuilder()
                .addQueryParameter("artist", normalized.leadArtist)
                .apply {
                    normalized.cleanAlbum?.takeIf { it.isNotBlank() }?.let { addQueryParameter("album", it) }
                    addQueryParameter("title", normalized.cleanTitle)
                }
                .build().toString()
        val payload = fetch(url) ?: return null
        val primary = payload.squareUrl ?: payload.tallUrl ?: return null
        val fallback = payload.tallUrl?.takeIf { it != primary }
        val artist = payload.artist ?: return null
        val album = payload.album
        // Verify returned artist (and album when both sides know it) to prevent false positives.
        if (album != null && AppleMotionProvider.isCompilation(album)) return null
        val format = if (payload.tallUrl != null) CanvasFormat.APPLE_TALL else CanvasFormat.APPLE_SQUARE
        return CanvasCandidate(
            url = primary,
            fallbackUrl = fallback,
            title = normalized.cleanTitle,
            artist = artist,
            album = album,
            portraitUrl = payload.tallUrl,
            format = format,
            albumFallback = true,
        )
    }

    override suspend fun findAlbum(query: AlbumMotionQuery): AlbumMotionCandidate? {
        val leadArtist = ArtworkQueryNormalizer.extractArtists(query.artists).firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val cleanAlbum = ArtworkQueryNormalizer.scrubAlbum(query.albumTitle, stripEditions = false) ?: return null
        val url =
            searchUrl.toHttpUrl().newBuilder()
                .addQueryParameter("artist", leadArtist)
                .addQueryParameter("album", cleanAlbum)
                .build().toString()
        val payload = fetch(url) ?: return null
        val primary = payload.squareUrl ?: payload.tallUrl ?: return null
        val fallback = payload.tallUrl?.takeIf { it != primary }
        return AlbumMotionCandidate(
            url = primary,
            fallbackUrl = fallback,
            artist = payload.artist,
            album = payload.album,
        )
    }

    private suspend fun fetch(url: String): M8tecPayload? {
        val response = http.get(url, mapOf("User-Agent" to CanvasConfig.USER_AGENT))
        return when {
            response.isSuccessful -> parse(response.body.orEmpty())
            response.code == 400 || response.code == 404 -> null
            else -> throw CanvasHttpException(response.code, "M8tec answered ${response.code}", response.retryAfterSec)
        }
    }

    companion object {
        const val SEARCH_URL = "https://artwork.m8tec.top/api/v1/artwork/search"
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        internal fun parse(body: String): M8tecPayload? {
            val obj = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            if (!obj.str("error").isNullOrBlank()) return null
            val square = obj.str("url")
            val tall = obj.str("url_tall")
            if (square == null && tall == null) return null
            return M8tecPayload(
                squareUrl = square,
                tallUrl = tall,
                artist = obj.str("artist"),
                album = obj.str("album"),
            )
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}
