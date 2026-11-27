/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.quickjs

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.Locale

@Serializable
data class SpineModule(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    @SerialName("author") val author: String = "",
    @SerialName("version") val version: String = "",
    @SerialName("code") val code: Int = 0,
    @SerialName("type") val type: String = "MODULE",
    @SerialName("description") val description: String = "",
    @SerialName("tags") private val declaredTags: List<String> = emptyList(),
    @SerialName("labels") private val declaredLabels: List<String> = emptyList(),
    @SerialName("download") val download: String = "",
    @SerialName("logo") val logo: String? = null,
    @SerialName("icon") val icon: String? = null,
) {
    val tags: List<String> get() = if (declaredTags.isNotEmpty()) declaredTags else declaredLabels

    val isLossless: Boolean
        get() = tags.any {
            val u = it.uppercase(Locale.ROOT)
            "LOSSLESS" in u || "HI-RES" in u || "FLAC" in u
        }

    val isDolbyAtmos: Boolean
        get() = tags.any {
            val u = it.uppercase(Locale.ROOT)
            "ATMOS" in u || "DOLBY" in u
        }
}

@Serializable
data class SpineSearchResult(
    @SerialName("id") val id: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("artist") val artist: String = "",
    @SerialName("album") val album: String = "",
    @SerialName("albumCover") val albumCover: String? = null,
    @SerialName("duration") val duration: Int = 0,
    @SerialName("audioQuality") val audioQuality: String = "",
    @SerialName("format") val format: String = "",
    @SerialName("availableQualities") val availableQualities: List<String> = emptyList(),
)

@Serializable
data class SpineSearchResponse(
    @SerialName("tracks") val tracks: List<SpineSearchResult> = emptyList(),
    @SerialName("total") val total: Int = 0,
)

@Serializable
data class SpineStreamResponse(
    @SerialName("streamUrl") val streamUrl: String? = null,
    @SerialName("url") val fallbackUrl: String? = null,
    @SerialName("track") val track: SpineStreamTrack? = null,
    @SerialName("error") val error: String? = null,
)

@Serializable
data class SpineStreamTrack(
    @SerialName("id") val id: String = "",
    @SerialName("audioQuality") val audioQuality: String = "",
    @SerialName("mimeType") val mimeType: String? = null,
    @SerialName("bitDepth") val bitDepth: Int? = null,
    @SerialName("sampleRate") val sampleRate: Double? = null,
    @SerialName("bitrate") val bitrate: Int? = null,
    @SerialName("audioModes") val audioModes: List<String>? = null,
)

/** Parses BitChord JS module index JSON under `category:*` keys. */
object SpineIndexParser {
    private val excludedCategories = setOf("category:artworks", "category:testing")
    private val listSerializer = ListSerializer(SpineModule.serializer())
    private val lenientJson = Json {
        isLenient = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun isIndexJson(body: String): Boolean {
        val obj = runCatching { lenientJson.decodeFromString(JsonObject.serializer(), body) }.getOrNull()
            ?: return false
        return obj.keys.any { it.startsWith("category:") }
    }

    fun parseModules(body: String): List<SpineModule> {
        val obj = lenientJson.decodeFromString(JsonObject.serializer(), body)
        return obj.entries
            .filter { it.key.startsWith("category:") && it.key !in excludedCategories }
            .flatMap { (_, value) ->
                runCatching { lenientJson.decodeFromJsonElement(listSerializer, value) }
                    .getOrElse { emptyList() }
            }
            .filter { it.id.isNotBlank() && it.download.isNotBlank() }
            .distinctBy { it.id }
    }
}
