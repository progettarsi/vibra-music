/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy

import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalModuleInfo
import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalStreamDrm
import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.core.ExternalTrackMetadata
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.FieldKind
import app.vibra.modules.core.ItemAddProblem
import app.vibra.modules.core.ItemsAddResult
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleChoice
import app.vibra.modules.core.ModuleDiagnosticStep
import app.vibra.modules.core.ModuleEcosystem
import app.vibra.modules.core.ModuleField
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleItem
import app.vibra.modules.core.ModuleOption
import app.vibra.modules.core.ModuleServer
import app.vibra.modules.core.ModuleSignInSpec
import app.vibra.modules.core.ServerAddProblem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Base64

/** JSON wire codec matching Mochy's `com.mochyy.mochymusic.module.bridge.Wire` protocol. */
object MochyWire {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val emptyObj = JsonObject(emptyMap())

    data class OpenedModule(
        val info: ExternalModuleInfo,
        val rawCapabilities: Set<ModuleCapability>,
        val signInSpec: ModuleSignInSpec?,
        val serverList: Boolean,
        val itemList: Boolean,
        val itemsLabel: String,
        val itemsAbout: String,
    )

    data class BridgedHttpRequest(
        val url: String,
        val method: String,
        val headers: Map<String, String>,
        val contentType: String?,
    )

    fun parseJson(raw: String): JsonElement =
        runCatching { json.parseToJsonElement(raw) }.getOrDefault(emptyObj)

    fun parseObject(raw: String): JsonObject =
        parseJson(raw) as? JsonObject ?: emptyObj

    fun openedFrom(raw: String): OpenedModule {
        val o = parseObject(raw)
        val infoObj = o.obj("info")
        val id = infoObj.text("id").orEmpty()
        val info = ExternalModuleInfo(
            id = id,
            name = infoObj.text("name") ?: id,
            version = infoObj.text("version") ?: "1.0",
            description = infoObj.text("description").orEmpty(),
            ecosystem = ModuleEcosystem.MOCHY_CODE,
            author = infoObj.text("author"),
            sourceUrl = infoObj.text("sourceUrl"),
            iconUrl = o.text("icon"),
            bannerUrl = o.text("banner"),
        )
        val caps = o.strings("adds").mapNotNull { feature ->
            when (feature) {
                "AudioSource" -> ModuleCapability.AUDIO_SOURCE
                "Lyrics" -> ModuleCapability.LYRICS
                "Metadata" -> ModuleCapability.METADATA
                "Look" -> ModuleCapability.UI_MODIFICATION
                "AudioProcessor" -> ModuleCapability.AUDIO_PROCESSOR
                else -> null
            }
        }.toSet()
        val signInObj = o["signIn"] as? JsonObject
        val signIn = signInObj?.let { s ->
            ModuleSignInSpec(
                startUrl = s.text("startUrl").orEmpty(),
                origins = s.strings("origins"),
                sessionOrigins = s.strings("sessionOrigins").toSet(),
                desktopSite = s.bool("desktopSite"),
                title = s.text("title") ?: info.name,
                subtitle = s.text("subtitle").orEmpty(),
            )
        }
        return OpenedModule(
            info = info,
            rawCapabilities = caps,
            signInSpec = signIn,
            serverList = o.bool("servers"),
            itemList = o.bool("items"),
            itemsLabel = o.text("itemsLabel").orEmpty(),
            itemsAbout = o.text("itemsAbout").orEmpty(),
        )
    }

    fun accountFrom(elem: JsonElement): ModuleHealth {
        val o = elem as? JsonObject ?: return ModuleHealth.SignInRequired
        return when (o.text("state")?.lowercase()) {
            "signedin" -> ModuleHealth.Ok((o.text("text") ?: o.text("label"))?.takeIf { it.isNotBlank() })
            "expired" -> ModuleHealth.Expired(o.text("text") ?: o.text("reason") ?: "Session expired")
            else -> ModuleHealth.SignInRequired
        }
    }

    fun choicesFrom(elem: JsonElement): List<ModuleChoice> =
        elem.objects().map { c ->
            ModuleChoice(
                id = c.text("id").orEmpty(),
                label = c.text("label").orEmpty(),
                options = c["options"].objects().map { opt ->
                    ModuleOption(
                        id = opt.text("id").orEmpty(),
                        label = opt.text("label").orEmpty(),
                        description = opt.text("description").orEmpty(),
                    )
                },
            )
        }

    fun fieldsFrom(elem: JsonElement): List<ModuleField> =
        elem.objects().map { f ->
            val kind = when (f.text("kind")) {
                "Select" -> FieldKind.SELECT
                "Toggle" -> FieldKind.TOGGLE
                else -> FieldKind.TEXT
            }
            ModuleField(
                id = f.text("id").orEmpty(),
                label = f.text("label").orEmpty(),
                kind = kind,
                options = f["options"].objects().map { opt ->
                    ModuleOption(
                        id = opt.text("id").orEmpty(),
                        label = opt.text("label").orEmpty(),
                        description = opt.text("description").orEmpty(),
                    )
                },
                default = f.text("default").orEmpty(),
                hint = f.text("hint").orEmpty(),
                description = f.text("description").orEmpty(),
            )
        }

    fun trackToJson(track: ExternalTrackQuery): JsonObject = buildJsonObject {
        put("title", track.title)
        put("artists", JsonArray(track.artists.map(::JsonPrimitive)))
        track.album?.let { put("album", it) }
        track.durationMs?.let { put("durationMs", it) }
        track.isrc?.let { put("isrc", it) }
        track.videoId?.let { put("videoId", it) }
    }

    fun mapToJson(map: Map<String, String>): JsonObject =
        JsonObject(map.mapValues { JsonPrimitive(it.value) })

    fun mapFrom(elem: JsonElement?): Map<String, String> =
        (elem as? JsonObject)
            ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
            ?.toMap()
            .orEmpty()

    fun resolveArgsJson(track: ExternalTrackQuery, picks: Map<String, String>): String =
        buildJsonObject {
            put("track", trackToJson(track))
            put("picks", mapToJson(picks))
        }.toString()

    fun stepFrom(elem: JsonElement): ModuleDiagnosticStep {
        val o = elem as? JsonObject ?: return ModuleDiagnosticStep("Check", false, "Invalid response")
        val ok = (o["ok"] as? JsonPrimitive)?.let { if (it.isString && it.content == "null") null else it.booleanOrNull }
        return ModuleDiagnosticStep(
            name = o.text("name") ?: "Step",
            ok = ok,
            detail = o.text("detail").orEmpty(),
        )
    }

    fun resultFrom(
        elem: JsonElement,
        sourceId: String,
        sourceName: String,
        licenseAcquirer: (id: String, challenge: ByteArray) -> ByteArray,
    ): ExternalResolveResult {
        val o = elem as? JsonObject ?: return ExternalResolveResult.Unavailable("Invalid module response")
        (o["found"] as? JsonObject)?.let { s ->
            val m = s.obj("matched")
            val widevine = s["widevine"] as? JsonObject
            val drm = widevine?.let { d ->
                val licId = d.text("license").orEmpty()
                val initData = d.strings("initData").mapNotNull { encoded ->
                    runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
                }
                ExternalStreamDrm.Widevine(
                    acquireLicense = { challenge -> licenseAcquirer(licId, challenge) },
                    initData = initData,
                )
            }
            val format = when (s.text("format")) {
                "Hls" -> ExternalStreamFormat.HLS
                "Dash" -> ExternalStreamFormat.DASH
                else -> ExternalStreamFormat.PROGRESSIVE
            }
            val codec = s.text("codec")
            val isAtmos = codec.equals("DOLBY ATMOS", true) ||
                s.text("qualityLabel").orEmpty().contains("atmos", true)
            return ExternalResolveResult.Found(
                ExternalAudioStream(
                    url = s.text("url").orEmpty(),
                    format = format,
                    headers = mapFrom(s["headers"]),
                    drm = drm,
                    sourceId = sourceId,
                    sourceLabel = s.text("sourceLabel") ?: sourceName,
                    qualityLabel = s.text("qualityLabel") ?: "Stream",
                    codec = codec,
                    sampleRateHz = (s["sampleRateHz"] as? JsonPrimitive)?.intOrNull,
                    isDolbyAtmos = isAtmos,
                    allowsDownload = drm == null && format == ExternalStreamFormat.PROGRESSIVE,
                    matchedTitle = m.text("title").orEmpty(),
                    matchedArtist = m.text("artist").orEmpty(),
                    matchedDurationMs = m.long("durationMs"),
                    confidence = (m["confidence"] as? JsonPrimitive)?.contentOrNull?.toFloatOrNull() ?: 0f,
                ),
            )
        }
        o.text("notFound")?.let { return ExternalResolveResult.NotFound(it) }
        return ExternalResolveResult.Unavailable(o.text("unavailable") ?: "Unavailable")
    }

    fun metadataFrom(elem: JsonElement): ExternalTrackMetadata? {
        val o = elem as? JsonObject ?: return null
        val found = ExternalTrackMetadata(
            album = o.text("album"),
            releaseDate = o.text("releaseDate"),
            genres = o.strings("genres"),
            writers = o.strings("writers"),
            producers = o.strings("producers"),
            label = o.text("label"),
            about = o.text("about"),
            coverUrl = o.text("coverUrl"),
            isrc = o.text("isrc"),
        )
        return found.takeIf { it != ExternalTrackMetadata() }
    }

    fun serversFrom(elem: JsonElement): List<ModuleServer> =
        elem.objects().map { o ->
            ModuleServer(
                url = o.text("url").orEmpty(),
                name = o.text("name").orEmpty(),
                builtIn = o.bool("builtIn"),
            )
        }

    fun serverProblemFrom(raw: String): ServerAddProblem? {
        val text = (parseJson(raw) as? JsonPrimitive)?.contentOrNull ?: return null
        return when (text) {
            "NotALink" -> ServerAddProblem.NOT_A_LINK
            "Unreachable" -> ServerAddProblem.UNREACHABLE
            "NotAServer" -> ServerAddProblem.NOT_A_SERVER
            "AlreadyAdded" -> ServerAddProblem.ALREADY_ADDED
            else -> null
        }
    }

    fun itemsFrom(elem: JsonElement): List<ModuleItem> =
        elem.objects().map { o ->
            ModuleItem(
                id = o.text("id").orEmpty(),
                name = o.text("name").orEmpty(),
                detail = o.text("detail").orEmpty(),
                icon = o.text("icon"),
                working = (o["working"] as? JsonPrimitive)?.booleanOrNull,
            )
        }

    fun itemsAddedFrom(elem: JsonElement): ItemsAddResult {
        val o = elem as? JsonObject ?: return ItemsAddResult.Problem(ItemAddProblem.BROKEN)
        if (o["added"] is JsonArray) {
            return ItemsAddResult.Added(o.strings("added"))
        }
        val problem = when (o.text("problem")) {
            "NotAZip" -> ItemAddProblem.NOT_A_ZIP
            "NotALink" -> ItemAddProblem.NOT_A_LINK
            "Unreachable" -> ItemAddProblem.UNREACHABLE
            "NothingFound" -> ItemAddProblem.NOTHING_FOUND
            "TooBig" -> ItemAddProblem.TOO_BIG
            else -> ItemAddProblem.BROKEN
        }
        return ItemsAddResult.Problem(problem)
    }

    fun httpRequestFrom(rawHead: String): BridgedHttpRequest {
        val o = parseObject(rawHead)
        return BridgedHttpRequest(
            url = o.text("url").orEmpty(),
            method = o.text("method") ?: "GET",
            headers = mapFrom(o["headers"]),
            contentType = o.text("contentType"),
        )
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: emptyObj
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    private fun JsonElement?.objects(): List<JsonObject> =
        (this as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
}
