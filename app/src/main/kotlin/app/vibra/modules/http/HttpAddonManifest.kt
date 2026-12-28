/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.http

import app.vibra.modules.core.FieldKind
import app.vibra.modules.core.FieldRange
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleField
import app.vibra.modules.core.ModuleOption
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.net.URI

/** Unified manifest parser supporting both BitChord Addon and Mochy WebModule JSON schemas. */
@Serializable
data class HttpAddonManifest(
    @SerialName("id") val id: String = "",
    @SerialName("packId") val packId: String? = null,
    @SerialName("name") val name: String = "",
    @SerialName("version") val version: String = "",
    @SerialName("description") val description: String = "",
    @SerialName("author") val author: String? = null,
    @SerialName("icon") val icon: String? = null,
    @SerialName("banner") val banner: String? = null,
    @SerialName("resources") val resources: List<JsonElement> = emptyList(),
    @SerialName("settings") val settings: List<Setting> = emptyList(),
    @SerialName("url") val url: String? = null,
    @SerialName("code") val code: String? = null,
    @SerialName("codePath") val codePath: String? = null,
    @SerialName("capabilities") val capabilitiesBitmask: Int? = null,
    @SerialName("providers") val providers: List<PackProvider> = emptyList(),
    @SerialName("allowDownloads") val allowDownloads: JsonElement? = null,
    @SerialName("checkValidLossless") val checkValidLossless: JsonElement? = null,
    @SerialName("bitchordAuth") val bitchordAuth: JsonElement? = null,
) {
    @Serializable
    data class PackProvider(
        @SerialName("id") val id: String = "",
        @SerialName("name") val name: String = "",
        @SerialName("entryClass") val entryClass: String? = null,
        @SerialName("capabilities") val capabilities: Int? = null,
    )

    val resolvedId: String get() = id.ifBlank { packId.orEmpty() }
    val resolvedCode: String? get() = code?.takeIf { it.isNotBlank() } ?: codePath?.takeIf { it.isNotBlank() }
    val primaryEntryClass: String? get() = providers.firstNotNullOfOrNull { it.entryClass?.takeIf(String::isNotBlank) }
    @Serializable
    data class Setting(
        @SerialName("key") val key: String = "",
        @SerialName("label") val label: String? = null,
        @SerialName("type") val type: String? = null,
        @SerialName("default") val default: JsonElement? = null,
        @SerialName("options") val options: List<JsonElement> = emptyList(),
        @SerialName("description") val description: String? = null,
        @SerialName("hint") val hint: String? = null,
        @SerialName("min") val min: Float? = null,
        @SerialName("max") val max: Float? = null,
        @SerialName("step") val step: Float? = null,
    ) {
        val defaultValue: String? get() = default.asQueryValue()

        val optionValues: List<String> get() = options.mapNotNull(::optionValue)

        val range: FieldRange?
            get() {
                if (type?.trim()?.lowercase() !in SLIDER_NAMES) return null
                val low = (min ?: 0f).takeIf { it.isFinite() } ?: 0f
                val high = (max ?: 1f).takeIf { it.isFinite() && it > low } ?: (low + 1f)
                return FieldRange(low, high, step?.takeIf { it.isFinite() && it > 0f && it < high - low })
            }

        val kind: FieldKind
            get() = when (type?.trim()?.lowercase()) {
                "select", "list", "choice" -> FieldKind.SELECT
                "toggle", "switch", "bool", "boolean" -> FieldKind.TOGGLE
                in SLIDER_NAMES -> FieldKind.SLIDER
                "text", "string", "input" -> FieldKind.TEXT
                else -> when {
                    options.isNotEmpty() -> FieldKind.SELECT
                    defaultValue?.lowercase() in setOf("true", "false") -> FieldKind.TOGGLE
                    else -> FieldKind.TEXT
                }
            }

        fun toModuleField(): ModuleField = ModuleField(
            id = key,
            label = label?.takeIf { it.isNotBlank() } ?: key.replaceFirstChar { it.uppercase() },
            kind = kind,
            options = options.mapNotNull { option ->
                val value = optionValue(option) ?: return@mapNotNull null
                val obj = option as? JsonObject
                val optLabel = obj?.get("label")?.asQueryValue() ?: value
                val optDesc = obj?.get("description")?.asQueryValue().orEmpty()
                ModuleOption(value, optLabel, optDesc)
            },
            default = defaultValue ?: range?.start?.toString() ?: when (kind) {
                FieldKind.SELECT -> optionValues.firstOrNull().orEmpty()
                FieldKind.TOGGLE -> "false"
                FieldKind.TEXT, FieldKind.SLIDER -> ""
            },
            hint = hint.orEmpty(),
            description = description.orEmpty(),
            range = range,
        )
    }

    val resourceNames: Set<String>
        get() = resources.mapNotNull { elem ->
            when (elem) {
                is JsonPrimitive -> elem.contentOrNull
                is JsonObject -> elem["name"]?.asQueryValue() ?: elem["id"]?.asQueryValue()
                else -> null
            }?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        }.toSet()

    val requiresBitChordAuth: Boolean get() = bitchordAuth.asFlag() ?: false
    val downloadsAllowed: Boolean get() = allowDownloads.asFlag() ?: true
    val requiresLosslessOutput: Boolean get() = checkValidLossless.asFlag() ?: false

    val declaredCapabilities: Set<ModuleCapability>
        get() = buildSet {
            val mask = capabilitiesBitmask ?: providers.fold(0) { acc, p -> acc or (p.capabilities ?: 0) }
            if (mask != 0) {
                // Mochy Pack v2 bitmask: 512 = lyrics, 1/2/4/8 = audio/search/stream, 16/32/64/128/256 = metadata/catalog
                if ((mask and 512) != 0) add(ModuleCapability.LYRICS)
                if ((mask and 0x0F) != 0) add(ModuleCapability.AUDIO_SOURCE)
                if ((mask and 0x1F0) != 0) add(ModuleCapability.METADATA)
            }
            val names = resourceNames
            if ("search" in names || "stream" in names) add(ModuleCapability.AUDIO_SOURCE)
            if ("lyrics" in names) add(ModuleCapability.LYRICS)
            if ("metadata" in names) add(ModuleCapability.METADATA)
            if (isEmpty() && names.isEmpty()) add(ModuleCapability.AUDIO_SOURCE)
        }

    fun setting(key: String): Setting? = settings.firstOrNull { it.key.equals(key, ignoreCase = true) }

    companion object {
        private val SLIDER_NAMES = setOf("slider", "range", "number")
        private val LENIENT_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            coerceInputValues = true
        }

        fun parse(raw: String): Pair<HttpAddonManifest, JsonObject>? {
            val element = runCatching { LENIENT_JSON.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: return null
            val manifest = runCatching { LENIENT_JSON.decodeFromJsonElement(serializer(), element) }.getOrNull()
                ?: return null
            return manifest to element
        }

        fun stableId(baseUrl: String, manifest: HttpAddonManifest): String {
            val own = manifest.id.ifBlank { runCatching { URI(baseUrl).host }.getOrNull().orEmpty() }
            return "http." + own.lowercase().replace(Regex("[^a-z0-9._-]"), "-").ifBlank { "addon" }
        }
    }
}

@Serializable
data class HttpSearchResponse(
    @SerialName("tracks") val tracks: List<HttpSearchTrack> = emptyList(),
)

@Serializable
data class HttpSearchTrack(
    @SerialName("id") val id: String = "",
    @SerialName("trackId") val trackId: String? = null,
    @SerialName("title") val title: String = "",
    @SerialName("artist") val artist: String = "",
    @SerialName("artistNames") val artistNames: List<String> = emptyList(),
    @SerialName("album") val album: String? = null,
    @SerialName("albumTitle") val albumTitle: String? = null,
    @SerialName("releaseTitle") val releaseTitle: String? = null,
    @SerialName("duration") val duration: Double? = null,
    @SerialName("artworkURL") val artworkURL: String? = null,
    @SerialName("albumArtworkURL") val albumArtworkURL: String? = null,
    @SerialName("artwork") val artworkAlt: String? = null,
    @SerialName("playable") val playable: Boolean? = null,
    @SerialName("format") val format: String = "",
    @SerialName("audioQuality") val audioQuality: String = "",
    @SerialName("audioMode") val audioMode: String? = null,
    @SerialName("audioModes") val audioModes: List<String> = emptyList(),
    @SerialName("atmos") val atmos: Boolean? = null,
    @SerialName("streamURL") val streamURL: String? = null,
    @SerialName("isrc") val isrc: String? = null,
) {
    val resolvedId: String get() = trackId?.ifBlank { null } ?: id

    val resolvedArtist: String
        get() = artist.ifBlank { artistNames.filter { it.isNotBlank() }.joinToString(", ") }

    val resolvedAlbum: String?
        get() = album?.ifBlank { null } ?: albumTitle?.ifBlank { null } ?: releaseTitle?.ifBlank { null }

    val isPlayable: Boolean get() = playable != false

    val durationMs: Long?
        get() = duration?.takeIf { it > 0.0 }?.let { if (it > 10_000.0) it.toLong() else (it * 1000.0).toLong() }

    val artwork: String?
        get() = artworkURL?.ifBlank { null }
            ?: albumArtworkURL?.ifBlank { null }
            ?: artworkAlt?.ifBlank { null }

    val isDolbyAtmos: Boolean
        get() = atmos == true || ATMOS_HINT.containsMatchIn(
            "$audioQuality ${audioMode.orEmpty()} ${audioModes.joinToString(" ")} $format",
        )

    val isHiRes: Boolean get() = HI_RES_HINT.containsMatchIn("$audioQuality $format")
}

@Serializable
data class HttpStreamResponse(
    @SerialName("url") val url: String = "",
    @SerialName("streamUrl") val streamUrl: String = "",
    @SerialName("streamURL") val streamUrlAlt: String = "",
    @SerialName("headers") val headers: Map<String, String> = emptyMap(),
    @SerialName("format") val format: String = "",
    @SerialName("quality") val quality: String = "",
    @SerialName("streamQuality") val streamQuality: String = "",
    @SerialName("audioQuality") val audioQuality: String = "",
    @SerialName("codec") val codec: String? = null,
    @SerialName("fileCodec") val fileCodec: String? = null,
    @SerialName("container") val container: String? = null,
    @SerialName("containerFormat") val containerFormat: String? = null,
    @SerialName("manifest") val manifest: String? = null,
    @SerialName("mediaType") val mediaType: String? = null,
    @SerialName("mimeType") val mimeType: String? = null,
    @SerialName("encrypted") val encrypted: JsonElement? = null,
    @SerialName("sampleRate") val sampleRate: Double? = null,
    @SerialName("bitDepth") val bitDepth: Double? = null,
    @SerialName("bitrate") val bitrate: Double? = null,
    @SerialName("audioMode") val audioMode: String? = null,
    @SerialName("audioModes") val audioModes: List<String> = emptyList(),
    @SerialName("error") val error: String? = null,
) {
    val resolvedUrl: String
        get() = url.ifBlank { streamUrl.ifBlank { streamUrlAlt } }

    val isEncrypted: Boolean
        get() {
            val primitive = encrypted as? JsonPrimitive ?: return false
            primitive.booleanOrNull?.let { return it }
            val text = primitive.content.trim().lowercase()
            return text.isNotEmpty() && text != "false" && text != "none"
        }

    val qualityText: String get() = "$quality $streamQuality $audioQuality $format"

    val isDolbyAtmos: Boolean
        get() = ATMOS_HINT.containsMatchIn(
            "$qualityText ${audioMode.orEmpty()} ${audioModes.joinToString(" ")} ${codec.orEmpty()} ${fileCodec.orEmpty()}",
        )

    val sampleRateHz: Int?
        get() = sampleRate?.takeIf { it > 0 }?.let { if (it < 1000) (it * 1000).toInt() else it.toInt() }
            ?: KHZ_LABEL.find(qualityText)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * 1000).toInt() }

    val bits: Int?
        get() = bitDepth?.takeIf { it > 0 }?.toInt()
            ?: BIT_DEPTH_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 8..32 }

    val kbps: Int?
        get() = bitrate?.takeIf { it > 0 }?.let { if (it > 3000) (it / 1000).toInt() else it.toInt() }
            ?: KBPS_LABEL.find(qualityText)?.groupValues?.get(1)?.toIntOrNull()
}

private val ATMOS_HINT = Regex("""atmos|dolby|eac3[_-]?joc|ec-?3|ec\+3""", RegexOption.IGNORE_CASE)
private val HI_RES_HINT = Regex("""hi[-_ ]?res|24[-_ ]?bit""", RegexOption.IGNORE_CASE)
private val KBPS_LABEL = Regex("""(\d{2,4})\s*kbps""", RegexOption.IGNORE_CASE)
private val KHZ_LABEL = Regex("""([\d.]+)\s*kHz""", RegexOption.IGNORE_CASE)
private val BIT_DEPTH_LABEL = Regex("""(\d{1,2})\s*-?\s*bit""", RegexOption.IGNORE_CASE)

internal fun JsonElement?.asQueryValue(): String? {
    if (this == null || this is JsonNull) return null
    val primitive = this as? JsonPrimitive ?: return null
    return primitive.content.ifBlank { null }
}

internal fun JsonElement?.asFlag(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    primitive.booleanOrNull?.let { return it }
    return when (primitive.content.trim().lowercase()) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> primitive.content.toDoubleOrNull()?.let { it != 0.0 }
    }
}

private fun optionValue(option: JsonElement): String? =
    (option as? JsonObject)?.get("value").asQueryValue() ?: option.asQueryValue()
