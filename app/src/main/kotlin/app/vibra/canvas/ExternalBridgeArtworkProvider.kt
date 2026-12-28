/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import com.mochyy.mochymusic.module.bridge.shared.AnimatedArtworkBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Adapter bridging external `module-bridge` [AnimatedArtworkBridge] implementations into Vibra's
 * [AnimatedArtworkProvider] pipeline without coupling the player core to external APKs.
 */
class ExternalBridgeArtworkProvider(
    override val providerId: String,
    private val bridge: AnimatedArtworkBridge,
    override val supportedFormats: Set<CanvasFormat> =
        setOf(CanvasFormat.SPOTIFY_CANVAS, CanvasFormat.APPLE_TALL, CanvasFormat.APPLE_SQUARE, CanvasFormat.OTHER_PORTRAIT, CanvasFormat.OTHER_SQUARE),
) : AnimatedArtworkProvider {
    override val source = CanvasSource.EXTERNAL

    override suspend fun find(
        query: CanvasQuery,
        normalized: NormalizedArtworkQuery,
    ): CanvasCandidate? {
        if (!normalized.isIdentifiable) return null
        val payload =
            buildJsonObject {
                put("mediaId", query.mediaId)
                put("title", normalized.cleanTitle)
                put("artists", buildJsonArray { normalized.artists.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                normalized.cleanAlbum?.let { put("album", it) }
                normalized.durationSec?.let { put("durationSec", it) }
                normalized.isrc?.let { put("isrc", it) }
            }.toString()
        val raw = bridge.resolveAnimatedArtwork(payload)?.takeIf { it.isNotBlank() } ?: return null
        return parseCandidate(raw)
    }

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        internal fun parseCandidate(rawJson: String): CanvasCandidate? {
            val obj = runCatching { JSON.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
            val url = obj.str("url") ?: obj.str("portraitUrl") ?: return null
            val portrait = obj.str("portraitUrl")
            val format = runCatching { obj.str("format")?.let(CanvasFormat::valueOf) }.getOrNull()
            return CanvasCandidate(
                url = url,
                fallbackUrl = obj.str("fallbackUrl"),
                title = obj.str("title"),
                artist = obj.str("artist"),
                album = obj.str("album"),
                portraitUrl = portrait,
                portraitFallbackUrl = obj.str("portraitFallbackUrl"),
                format = format,
            )
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }
}
