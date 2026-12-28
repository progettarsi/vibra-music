/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Lightweight login-free iTunes Search API helper used to resolve accurate numeric Apple Music
 * album IDs (`collectionId`) for album-level motion lookups (`boidu /?id=...`, `amp /albums/{id}`).
 */
internal class ItunesAlbumResolver(
    private val http: CanvasHttp,
    private val country: String = defaultCountry(),
) {
    data class ResolvedAlbum(
        val appleAlbumId: String,
        val albumTitle: String,
        val artistName: String,
        val albumUrl: String?,
    )

    suspend fun resolveAlbum(
        albumTitle: String,
        artists: List<String>,
    ): ResolvedAlbum? {
        val leadArtist = ArtworkQueryNormalizer.extractArtists(artists).firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val cleanAlbum = ArtworkQueryNormalizer.scrubAlbum(albumTitle, stripEditions = true) ?: return null
        val term =
            buildString {
                if (!cleanAlbum.contains(leadArtist, ignoreCase = true)) append(leadArtist).append(' ')
                append(cleanAlbum)
            }
        val url =
            ITUNES_SEARCH.toHttpUrl().newBuilder()
                .addQueryParameter("term", term)
                .addQueryParameter("entity", "album")
                .addQueryParameter("country", country)
                .addQueryParameter("limit", "8")
                .build().toString()
        val response = http.get(url, mapOf("User-Agent" to CanvasConfig.USER_AGENT))
        if (response.code == 404) return null
        if (!response.isSuccessful) {
            throw CanvasHttpException(response.code, "iTunes search answered ${response.code}", response.retryAfterSec)
        }
        return parseAlbums(response.body.orEmpty()).firstOrNull { candidate ->
            !AppleMotionProvider.isCompilation(candidate.albumTitle) &&
                ArtworkQueryNormalizer.acceptsAlbum(albumTitle, artists, candidate.albumTitle, candidate.artistName)
        }
    }

    companion object {
        private const val ITUNES_SEARCH = "https://itunes.apple.com/search"
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        fun defaultCountry(): String =
            Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "US"

        internal fun parseAlbums(body: String): List<ResolvedAlbum> {
            val results =
                runCatching { JSON.parseToJsonElement(body).jsonObject["results"]?.jsonArray }
                    .getOrNull() ?: return emptyList()
            return results.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["collectionId"]?.jsonPrimitive?.longOrNull?.toString() ?: return@mapNotNull null
                val title = obj["collectionName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val artist = obj["artistName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val albumUrl = obj["collectionViewUrl"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ResolvedAlbum(appleAlbumId = id, albumTitle = title, artistName = artist, albumUrl = albumUrl)
            }
        }
    }
}
