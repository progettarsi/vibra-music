/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy

import android.content.Context
import app.vibra.modules.core.AudioSourceCapability
import app.vibra.modules.core.DiagnosticsCapability
import app.vibra.modules.core.ExternalModule
import app.vibra.modules.core.ExternalModuleInfo
import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalTrackMetadata
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.ItemListCapability
import app.vibra.modules.core.ItemsAddResult
import app.vibra.modules.core.LyricsCapability
import app.vibra.modules.core.MetadataCapability
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleChoice
import app.vibra.modules.core.ModuleDiagnosticStep
import app.vibra.modules.core.ModuleField
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleItem
import app.vibra.modules.core.ModuleServer
import app.vibra.modules.core.ModuleSignInSpec
import app.vibra.modules.core.ServerAddProblem
import app.vibra.modules.core.ServerListCapability
import app.vibra.modules.core.SignInCapability
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.ModuleVault
import app.vibra.modules.security.SecretGuard
import com.mochyy.mochymusic.module.bridge.shared.BridgeReply
import com.mochyy.mochymusic.module.bridge.shared.BridgeResponse
import com.mochyy.mochymusic.module.bridge.shared.HostBridge
import com.mochyy.mochymusic.module.bridge.shared.ModuleBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Wraps a Mochy `ModuleBridge` into vibra's unified [ExternalModule] capabilities.
 * UI (`look`) and `SurfaceBridge` calls are intentionally never invoked.
 */
class MochyBridgeAdapter internal constructor(
    private val filesDir: File,
    private val bridge: ModuleBridge,
    private val opened: MochyWire.OpenedModule,
    override val capabilities: Set<ModuleCapability>,
    baseHttpClient: OkHttpClient,
    private val vaultGet: (String) -> String?,
    private val vaultSet: (String, String?) -> Unit,
) : ExternalModule,
    AudioSourceCapability,
    LyricsCapability,
    MetadataCapability,
    SignInCapability,
    ServerListCapability,
    ItemListCapability,
    DiagnosticsCapability {

    constructor(
        context: Context,
        bridge: ModuleBridge,
        opened: MochyWire.OpenedModule,
        capabilities: Set<ModuleCapability>,
        baseHttpClient: OkHttpClient,
        vault: ModuleVault,
    ) : this(
        filesDir = context.filesDir,
        bridge = bridge,
        opened = opened,
        capabilities = capabilities,
        baseHttpClient = baseHttpClient,
        vaultGet = vault::get,
        vaultSet = vault::set,
    )

    override val info: ExternalModuleInfo = opened.info
    override val signInSpec: ModuleSignInSpec? = opened.signInSpec

    private val sandboxClient = ModuleUrlGuard.buildSandboxedClient(baseHttpClient)
    private val callIds = AtomicLong(1L)
    private val moduleFolder: File by lazy {
        File(filesDir, "vibra_modules/data/${ModuleVault.sanitizeSegment(opened.info.id)}").apply { mkdirs() }
    }

    init {
        bridge.attach(HostEnd())
    }

    override val choices: List<ModuleChoice>
        get() = runCatching { MochyWire.choicesFrom(ask("choices")) }.getOrDefault(emptyList())

    override val fields: List<ModuleField>
        get() = runCatching { MochyWire.fieldsFrom(ask("fields")) }.getOrDefault(emptyList())

    override fun onFieldsChanged(values: Map<String, String>) {
        runCatching {
            ask("onFields", buildJsonObject { put("values", MochyWire.mapToJson(values)) }.toString())
        }
    }

    override fun health(): ModuleHealth =
        runCatching { MochyWire.accountFrom(ask("accountState")) }
            .getOrElse { ModuleHealth.Unreachable(it.message ?: "Module error") }

    override suspend fun verifyHealth(): ModuleHealth = verifyAccount()

    override suspend fun verifyAccount(): ModuleHealth =
        try {
            MochyWire.accountFrom(call("verifyAccount"))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            ModuleHealth.Unreachable(t.message ?: "Verification failed")
        }

    override fun onSignInHeader(name: String, value: String, url: String): Boolean =
        runCatching {
            val args = buildJsonObject {
                put("name", name)
                put("value", value)
                put("url", url)
            }.toString()
            (ask("onSignInHeader", args) as? JsonPrimitive)?.contentOrNull == "true"
        }.getOrDefault(false)

    override fun signOut() {
        runCatching { ask("signOut") }
    }

    override suspend fun resolve(
        track: ExternalTrackQuery,
        picks: Map<String, String>,
        isMetered: Boolean,
    ): ExternalResolveResult {
        if (ModuleCapability.AUDIO_SOURCE !in capabilities) {
            return ExternalResolveResult.Unavailable("${info.name} has no audio source")
        }
        val effectivePicks = applyMeteredCap(picks, isMetered)
        val elem = call("resolve", MochyWire.resolveArgsJson(track, effectivePicks))
        val res = MochyWire.resultFrom(elem, info.id, info.name, ::acquireLicense)
        return sanitizeResult(res)
    }

    override suspend fun resolveById(
        trackId: String,
        picks: Map<String, String>,
        directStreamUrl: String?,
        isMetered: Boolean,
        stereoOnly: Boolean,
    ): ExternalResolveResult =
        ExternalResolveResult.Unavailable("Direct ID resolution not supported by Mochy Code module")

    override suspend fun diagnose(
        track: ExternalTrackQuery,
        picks: Map<String, String>,
        report: (ModuleDiagnosticStep) -> Unit,
    ): ExternalResolveResult {
        if (ModuleCapability.AUDIO_SOURCE !in capabilities) {
            return ExternalResolveResult.Unavailable("${info.name} has no audio source")
        }
        val elem = call("diagnose", MochyWire.resolveArgsJson(track, picks)) { stepElem ->
            report(MochyWire.stepFrom(stepElem))
        }
        return sanitizeResult(MochyWire.resultFrom(elem, info.id, info.name, ::acquireLicense))
    }

    override suspend fun lyrics(track: ExternalTrackQuery): String? {
        if (ModuleCapability.LYRICS !in capabilities) return null
        val args = buildJsonObject { put("track", MochyWire.trackToJson(track)) }.toString()
        return (call("lyrics", args) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
    }

    override suspend fun metadata(track: ExternalTrackQuery): ExternalTrackMetadata? {
        if (ModuleCapability.METADATA !in capabilities) return null
        val args = buildJsonObject { put("track", MochyWire.trackToJson(track)) }.toString()
        return MochyWire.metadataFrom(call("metadata", args))
    }

    val supportsServers: Boolean get() = opened.serverList
    val supportsItems: Boolean get() = opened.itemList

    override val servers: List<ModuleServer>
        get() = if (!opened.serverList) emptyList() else MochyWire.serversFrom(ask("servers"))

    override suspend fun addServer(link: String): ServerAddProblem? {
        if (!opened.serverList) return ServerAddProblem.NOT_A_SERVER
        val raw = call("addServer", buildJsonObject { put("link", link) }.toString()).toString()
        return MochyWire.serverProblemFrom(raw)
    }

    override fun removeServer(url: String) {
        if (!opened.serverList) return
        ask("removeServer", buildJsonObject { put("url", url) }.toString())
    }

    override val itemsLabel: String get() = opened.itemsLabel
    override val itemsAbout: String get() = opened.itemsAbout

    override val items: List<ModuleItem>
        get() = if (!opened.itemList) emptyList() else MochyWire.itemsFrom(ask("items"))

    override suspend fun addZip(fileName: String, bytes: ByteArray): ItemsAddResult {
        if (!opened.itemList) return ItemsAddResult.Problem(app.vibra.modules.core.ItemAddProblem.BROKEN)
        val args = buildJsonObject { put("fileName", fileName) }.toString()
        return MochyWire.itemsAddedFrom(call("addZip", args, bytes))
    }

    override suspend fun addLink(link: String): ItemsAddResult {
        if (!opened.itemList) return ItemsAddResult.Problem(app.vibra.modules.core.ItemAddProblem.BROKEN)
        val args = buildJsonObject { put("link", link) }.toString()
        return MochyWire.itemsAddedFrom(call("addLink", args))
    }

    override fun removeItem(id: String) {
        if (!opened.itemList) return
        ask("removeItem", buildJsonObject { put("id", id) }.toString())
    }

    override fun close() {
        runCatching { bridge.close() }
    }

    private fun sanitizeResult(result: ExternalResolveResult): ExternalResolveResult {
        if (result !is ExternalResolveResult.Found) return result
        val sanitized = ModuleUrlGuard.sanitizeStream(result.stream)
            ?: return ExternalResolveResult.Unavailable("Stream blocked by security guard")
        return ExternalResolveResult.Found(sanitized)
    }

    private fun applyMeteredCap(picks: Map<String, String>, isMetered: Boolean): Map<String, String> {
        if (!isMetered) return picks
        val qualityChoice = choices.firstOrNull { it.id == "quality" } ?: return picks
        val saverOption = qualityChoice.options.firstOrNull { it.id.equals("high", true) }
            ?: qualityChoice.options.getOrNull(1)
            ?: return picks
        return picks + ("quality" to saverOption.id)
    }

    private fun acquireLicense(licenseId: String, challenge: ByteArray): ByteArray {
        val args = buildJsonObject { put("id", licenseId) }.toString()
        val encoded = Base64.getEncoder().encodeToString(challenge)
        val payload = buildJsonObject {
            put("id", licenseId)
            put("challenge", encoded)
        }.toString()
        val resp = ask("license", payload)
        val b64 = (resp as? JsonPrimitive)?.contentOrNull
            ?: (resp as? kotlinx.serialization.json.JsonObject)?.get("license")?.let { (it as? JsonPrimitive)?.contentOrNull }
            ?: throw IOException("Empty license response ($args)")
        return Base64.getDecoder().decode(b64)
    }

    private fun ask(method: String, args: String = "{}") =
        MochyWire.parseJson(bridge.ask(method, args))

    private suspend fun call(
        method: String,
        args: String = "{}",
        data: ByteArray? = null,
        onStep: (kotlinx.serialization.json.JsonElement) -> Unit = {},
    ) = suspendCancellableCoroutine { cont ->
        val id = callIds.getAndIncrement()
        val settled = AtomicBoolean(false)
        cont.invokeOnCancellation {
            settled.set(true)
            runCatching { bridge.cancel(id) }
        }
        bridge.start(
            id,
            method,
            args,
            data,
            object : BridgeReply {
                override fun step(json: String) {
                    if (settled.get()) return
                    val parsed = runCatching { MochyWire.parseJson(json) }.getOrNull() ?: return
                    runCatching { onStep(parsed) }
                }

                override fun done(json: String) {
                    if (!settled.compareAndSet(false, true)) return
                    val parsed = try {
                        MochyWire.parseJson(json)
                    } catch (t: Throwable) {
                        if (cont.isActive) {
                            cont.resumeWithException(IOException("Invalid JSON from module $method", t))
                        }
                        return
                    }
                    if (cont.isActive) cont.resume(parsed)
                }

                override fun failed(message: String) {
                    if (!settled.compareAndSet(false, true)) return
                    if (cont.isActive) cont.resumeWithException(IOException(message))
                }
            },
        )
    }

    private inner class HostEnd : HostBridge {
        override fun get(key: String): String? = vaultGet(key)

        override fun set(key: String, value: String?) = vaultSet(key, value)

        override fun http(head: String, body: ByteArray?): BridgeResponse {
            val req = MochyWire.httpRequestFrom(head)
            val resp = ModuleUrlGuard.executeSandboxed(
                client = sandboxClient,
                moduleId = info.id,
                url = req.url,
                method = req.method,
                headers = req.headers,
                body = body,
                contentType = req.contentType,
            )
            return BridgeResponse(
                code = resp.code,
                headers = MochyWire.mapToJson(resp.headers).toString(),
                body = resp.body,
            )
        }

        override fun log(message: String) {
            Timber.tag("Mochy:${info.id}").d(SecretGuard.redact(message))
        }

        override fun folder(): String = moduleFolder.absolutePath
    }
}
