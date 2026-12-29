/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Verified live response from `https://artwork.boidu.dev/?s=...&a=...&al=...&d=...` or `/?id=...`.
 * Returns both Apple Music HLS (`.m3u8`) and direct MP4 streams for square 1:1 and vertical 3:4.
 */
internal data class BoiduApplePayload(
    val name: String?,
    val artist: String?,
    val albumId: String?,
    val animatedSquareHls: String?,
    val animatedVerticalHls: String?,
    val mp4Square: String?,
    val mp4Vertical: String?,
    val error: String?,
) {
    val hasMotion: Boolean
        get() = !animatedSquareHls.isNullOrBlank() ||
            !animatedVerticalHls.isNullOrBlank() ||
            !mp4Square.isNullOrBlank() ||
            !mp4Vertical.isNullOrBlank()
}

/**
 * Verified live response from `https://artwork.boidu.dev/canvas?s=...&a=...&al=...&d=...`.
 */
internal data class BoiduCanvasPayload(
    val trackId: String?,
    val videoUrl: String?,
    val error: String?,
)

/**
 * Apple Music animated artwork (square 1:1 + tall 3:4, HLS primary + MP4 fallback) via
 * `artwork.boidu.dev`, with iTunes albumId fallback for tracks whose single release has no motion
 * artwork while their parent album does.
 */
class BoiduAppleMotionProvider(
    private val http: CanvasHttp,
    private val baseUrl: String = BASE_URL,
) : AnimatedArtworkProvider, AlbumMotionProvider {
    override val source = CanvasSource.BOIDU_APPLE
    override val providerId = "boidu_apple"
    override val supportedFormats = setOf(CanvasFormat.APPLE_TALL, CanvasFormat.APPLE_SQUARE)

    private val itunes = ItunesAlbumResolver(http)

    override suspend fun find(
        query: CanvasQuery,
        normalized: NormalizedArtworkQuery,
    ): CanvasCandidate? {
        if (!normalized.isIdentifiable) return null
        val steps = normalized.searchSteps()
        for (step in steps) {
            val url =
                baseUrl.toHttpUrl().newBuilder()
                    .addQueryParameter("s", step.title)
                    .addQueryParameter("a", step.artist)
                    .apply {
                        step.album?.takeIf { it.isNotBlank() }?.let { addQueryParameter("al", it) }
                        normalized.durationSec?.let { addQueryParameter("d", it.toString()) }
                    }
                    .build().toString()
            val payload = fetchApplePayload(url) ?: continue
            if (!payload.hasMotion) continue
            val candidate = toTrackCandidate(payload, normalized, albumFallback = false) ?: continue
            if (ArtworkQueryNormalizer.accepts(normalized, candidate, allowAlbumFallback = false)) {
                return candidate
            }
        }
        // Album-level fallback: if track lookups hit a single without motion, resolve albumId via iTunes.
        val albumTitle = normalized.cleanAlbum ?: return null
        if (AppleMotionProvider.isCompilation(albumTitle)) return null
        val resolvedAlbum =
            try {
                itunes.resolveAlbum(albumTitle, normalized.artists)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return null
        val byIdUrl =
            baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("id", resolvedAlbum.appleAlbumId)
                .build().toString()
        val albumPayload = fetchApplePayload(byIdUrl) ?: return null
        if (!albumPayload.hasMotion) return null
        return toTrackCandidate(albumPayload, normalized, albumFallback = true)
    }

    override suspend fun findAlbum(query: AlbumMotionQuery): AlbumMotionCandidate? {
        val resolved =
            try {
                itunes.resolveAlbum(query.albumTitle, query.artists)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return null
        val url =
            baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("id", resolved.appleAlbumId)
                .build().toString()
        val payload = fetchApplePayload(url) ?: return null
        if (!payload.hasMotion) return null
        // Prefer HLS as primary so Media3 respects adaptive mobile/low-data caps; MP4 as fallback.
        val primary = payload.animatedSquareHls ?: payload.mp4Square ?: payload.animatedVerticalHls ?: payload.mp4Vertical ?: return null
        val fallback = listOfNotNull(payload.mp4Square, payload.animatedVerticalHls, payload.mp4Vertical).firstOrNull { it != primary }
        return AlbumMotionCandidate(
            url = primary,
            fallbackUrl = fallback,
            artist = payload.artist ?: resolved.artistName,
            album = payload.name ?: resolved.albumTitle,
        )
    }

    private suspend fun fetchApplePayload(url: String): BoiduApplePayload? {
        val response = http.get(url, mapOf("User-Agent" to CanvasConfig.USER_AGENT))
        return when {
            response.isSuccessful -> parseApplePayload(response.body.orEmpty())
            response.code == 404 -> null
            else -> throw CanvasHttpException(response.code, "Boidu Apple answered ${response.code}", response.retryAfterSec)
        }
    }

    private fun toTrackCandidate(
        payload: BoiduApplePayload,
        normalized: NormalizedArtworkQuery,
        albumFallback: Boolean,
    ): CanvasCandidate? {
        // Prefer HLS primary (adaptive bitrate) with MP4 fallback.
        val squarePrimary = payload.animatedSquareHls ?: payload.mp4Square
        val tallPrimary = payload.animatedVerticalHls ?: payload.mp4Vertical
        val primary = squarePrimary ?: tallPrimary ?: return null
        val fallback =
            listOfNotNull(payload.mp4Square, payload.animatedVerticalHls, payload.mp4Vertical)
                .firstOrNull { it != primary }
        val portraitFallback = payload.mp4Vertical?.takeIf { it != tallPrimary }
        val format = if (tallPrimary != null) CanvasFormat.APPLE_TALL else CanvasFormat.APPLE_SQUARE
        return CanvasCandidate(
            url = primary,
            fallbackUrl = fallback,
            title = if (albumFallback) normalized.cleanTitle else payload.name,
            artist = payload.artist,
            album = if (albumFallback) payload.name ?: normalized.cleanAlbum else normalized.cleanAlbum,
            portraitUrl = tallPrimary,
            portraitFallbackUrl = portraitFallback,
            format = format,
            albumFallback = albumFallback,
        )
    }

    companion object {
        const val BASE_URL = "https://artwork.boidu.dev/"
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        internal fun parseApplePayload(body: String): BoiduApplePayload? {
            val obj = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val error = obj.str("error")
            if (!error.isNullOrBlank()) return null
            return BoiduApplePayload(
                name = obj.str("name"),
                artist = obj.str("artist"),
                albumId = obj.str("albumId"),
                animatedSquareHls = obj.str("animated"),
                animatedVerticalHls = obj.str("animatedVertical"),
                mp4Square = obj.str("videoUrl"),
                mp4Vertical = obj.str("videoUrlVertical"),
                error = error,
            )
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}

/**
 * Spotify Canvas (9:16 vertical MP4 on `canvaz.scdn.co`) via `https://artwork.boidu.dev/canvas`.
 */
class BoiduSpotifyCanvasProvider(
    private val http: CanvasHttp,
    private val baseUrl: String = CANVAS_URL,
) : AnimatedArtworkProvider {
    override val source = CanvasSource.BOIDU_SPOTIFY
    override val providerId = "boidu_spotify_canvas"
    override val supportedFormats = setOf(CanvasFormat.SPOTIFY_CANVAS)

    override suspend fun find(
        query: CanvasQuery,
        normalized: NormalizedArtworkQuery,
    ): CanvasCandidate? {
        if (!normalized.isIdentifiable) return null
        val step = normalized.searchSteps().firstOrNull() ?: return null
        val url =
            baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("s", step.title)
                .addQueryParameter("a", step.artist)
                .apply {
                    step.album?.takeIf { it.isNotBlank() }?.let { addQueryParameter("al", it) }
                    normalized.durationSec?.let { addQueryParameter("d", it.toString()) }
                }
                .build().toString()
        val response = http.get(url, mapOf("User-Agent" to CanvasConfig.USER_AGENT))
        if (response.code == 404) return null
        if (!response.isSuccessful) {
            throw CanvasHttpException(response.code, "Boidu Canvas answered ${response.code}", response.retryAfterSec)
        }
        val payload = parseCanvasPayload(response.body.orEmpty()) ?: return null
        val videoUrl = payload.videoUrl?.takeIf { CanvasUrls.isAcceptable(it) } ?: return null
        return CanvasCandidate(
            url = videoUrl,
            fallbackUrl = null,
            title = normalized.cleanTitle,
            artist = normalized.leadArtist,
            album = normalized.cleanAlbum,
            portraitUrl = videoUrl,
            format = CanvasFormat.SPOTIFY_CANVAS,
            trustedTrackMatch = true,
        )
    }

    companion object {
        const val CANVAS_URL = "https://artwork.boidu.dev/canvas"
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        internal fun parseCanvasPayload(body: String): BoiduCanvasPayload? {
            val obj = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val error = obj.str("error")
            if (!error.isNullOrBlank()) return null
            return BoiduCanvasPayload(
                trackId = obj.str("trackId"),
                videoUrl = obj.str("videoUrl"),
                error = error,
            )
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}
