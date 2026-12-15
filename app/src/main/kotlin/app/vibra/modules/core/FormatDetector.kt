/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import android.content.Context
import android.net.Uri
import app.vibra.modules.http.HttpAddonClient
import app.vibra.modules.http.HttpAddonManifest
import app.vibra.modules.mochy.MochyDexLoader
import app.vibra.modules.mochy.MochyGitHubResolver
import app.vibra.modules.quickjs.SpineIndexParser
import app.vibra.modules.security.ModuleUrlGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import java.io.File

/**
 * Automatically identifies external module/addon formats from a URL or local `.zip`/`.mochyymodule` URI
 * and applies [CapabilityPolicy] before installation.
 */
object FormatDetector {

    sealed interface DetectionResult {
        data class ReadyHttp(
            val id: String,
            val name: String,
            val version: String,
            val author: String?,
            val description: String,
            val baseUrl: String,
            val manifestJson: String,
            val manifest: HttpAddonManifest,
            val capabilities: Set<ModuleCapability>,
            val strippedUi: DeclaredUiExtension?,
            val strippedAudioFx: DeclaredAudioFx?,
            val ecosystem: ModuleEcosystem,
            val bitchordAuthRequired: Boolean,
        ) : DetectionResult

        data class ReadyQuickJsIndex(
            val id: String,
            val name: String,
            val indexUrl: String,
            val moduleCount: Int,
        ) : DetectionResult

        data class ReadyMochyCode(
            val id: String,
            val name: String,
            val version: String,
            val author: String?,
            val description: String,
            val manifestJson: String,
            val zipUri: Uri,
            val inspectedApk: MochyDexLoader.InspectedApk,
            val capabilities: Set<ModuleCapability>,
            val strippedUi: DeclaredUiExtension?,
            val strippedAudioFx: DeclaredAudioFx?,
            val gitHubSource: ModuleOrigin.GitHubRelease? = null,
        ) : DetectionResult

        data class BlockedUiOnly(val name: String) : DetectionResult
        data class BlockedAudioFxOnly(val name: String) : DetectionResult
        data class Unsupported(val reason: String) : DetectionResult
    }

    suspend fun inspectUrl(
        context: Context,
        baseHttpClient: OkHttpClient,
        rawUrl: String,
    ): DetectionResult = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return@withContext DetectionResult.Unsupported("Enter a valid URL")

        MochyGitHubResolver.parseRepo(trimmed)?.let { repo ->
            return@withContext when (val outcome = MochyGitHubResolver.downloadLatestModule(context, baseHttpClient, repo)) {
                is MochyGitHubResolver.DownloadOutcome.ZipFile -> {
                    val zipResult = inspectZip(context, Uri.fromFile(outcome.file))
                    if (zipResult is DetectionResult.ReadyMochyCode) {
                        zipResult.copy(
                            gitHubSource = ModuleOrigin.GitHubRelease(repo.owner, repo.repo, outcome.tag),
                        )
                    } else {
                        zipResult
                    }
                }
                MochyGitHubResolver.DownloadOutcome.NoRelease ->
                    DetectionResult.Unsupported("No published release on GitHub")
                MochyGitHubResolver.DownloadOutcome.NoModuleAsset ->
                    DetectionResult.Unsupported("Latest release has no .mochyymodule zip")
                MochyGitHubResolver.DownloadOutcome.Unreachable ->
                    DetectionResult.Unsupported("Could not reach GitHub")
            }
        }

        if (!ModuleUrlGuard.isSafeRemoteUrl(trimmed)) {
            return@withContext DetectionResult.Unsupported("URL is not a valid public HTTP(S) address")
        }

        val sandbox = ModuleUrlGuard.buildSandboxedClient(baseHttpClient)
        val normalizedBase = HttpAddonClient.normalizeBase(trimmed)

        // If user pasted a direct JSON URL (e.g. QuickJS index.json or manifest.json), inspect it first.
        val directJson = if (trimmed.substringBefore('?').endsWith(".json", ignoreCase = true)) {
            runCatching { ModuleUrlGuard.fetchCappedText(sandbox, "detect", trimmed) }.getOrNull()
        } else {
            null
        }

        if (directJson != null && SpineIndexParser.isIndexJson(directJson)) {
            val modules = SpineIndexParser.parseModules(directJson)
            if (modules.isEmpty()) {
                return@withContext DetectionResult.Unsupported("Module index listed no modules")
            }
            val host = runCatching { java.net.URI(trimmed).host }.getOrNull().orEmpty().ifBlank { "QuickJS Index" }
            val id = "qjs." + host.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
            return@withContext DetectionResult.ReadyQuickJsIndex(
                id = id,
                name = host,
                indexUrl = trimmed,
                moduleCount = modules.size,
            )
        }

        val manifestUrl = HttpAddonClient.manifestUrl(normalizedBase)
        val manifestBody = directJson ?: runCatching {
            ModuleUrlGuard.fetchCappedText(sandbox, "detect", manifestUrl)
        }.getOrNull()

        if (manifestBody != null) {
            if (SpineIndexParser.isIndexJson(manifestBody)) {
                val modules = SpineIndexParser.parseModules(manifestBody)
                if (modules.isEmpty()) {
                    return@withContext DetectionResult.Unsupported("Module index listed no modules")
                }
                val host = runCatching { java.net.URI(trimmed).host }.getOrNull().orEmpty().ifBlank { "QuickJS Index" }
                val id = "qjs." + host.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
                return@withContext DetectionResult.ReadyQuickJsIndex(id, host, trimmed, modules.size)
            }

            if (looksLikeHtmlWebsite(manifestBody)) {
                return@withContext DetectionResult.Unsupported("That URL points to a web page, not a module")
            }

            return@withContext classifyHttpManifest(normalizedBase, manifestBody)
        }

        // BitChord fallback: if /manifest.json is absent (404), probe /search?q=music.
        val probeClient = HttpAddonClient(normalizedBase, "detect", normalizedBase, baseHttpClient)
        val probe = probeClient.probeSearch()
        if (probe.isSuccess) {
            val host = runCatching { java.net.URI(normalizedBase).host }.getOrNull().orEmpty().ifBlank { normalizedBase }
            val synthetic = HttpAddonManifest(
                id = host,
                name = host,
                version = "1.0",
                resources = listOf(Json.parseToJsonElement("\"search\""), Json.parseToJsonElement("\"stream\"")),
            )
            return@withContext DetectionResult.ReadyHttp(
                id = HttpAddonManifest.stableId(normalizedBase, synthetic),
                name = synthetic.name,
                version = synthetic.version,
                author = null,
                description = "HTTP Addon ($host)",
                baseUrl = normalizedBase,
                manifestJson = """{"id":"$host","name":"$host","resources":["search","stream"]}""",
                manifest = synthetic,
                capabilities = setOf(ModuleCapability.AUDIO_SOURCE),
                strippedUi = null,
                strippedAudioFx = null,
                ecosystem = ModuleEcosystem.BITCHORD_ADDON,
                bitchordAuthRequired = false,
            )
        }

        DetectionResult.Unsupported("No manifest or compatible search endpoint found at that URL")
    }

    suspend fun inspectZip(context: Context, uri: Uri): DetectionResult = withContext(Dispatchers.IO) {
        val (manifestJson, root) = runCatching { MochyDexLoader.readManifestFromZip(context, uri) }.getOrNull()
            ?: return@withContext DetectionResult.Unsupported("Not a valid .mochyymodule or .zip archive")

        val parsed = HttpAddonManifest.parse(manifestJson)
            ?: return@withContext DetectionResult.Unsupported("Invalid manifest.json inside archive")
        val (manifest, rawObj) = parsed

        val codePath = manifest.code?.takeIf { it.isNotBlank() }
        if (codePath != null) {
            val inspected = MochyDexLoader.extractAndInspectApk(context, uri, root + codePath)
                ?: return@withContext DetectionResult.Unsupported("Missing or invalid module.apk inside archive")
            val declared =
                if (manifest.resourceNames.isEmpty() && rawObj.keys.any { it in CapabilityPolicy.UI_MANIFEST_KEYS || it == "audio" }) {
                    emptySet()
                } else {
                    manifest.declaredCapabilities
                }
            val decision = CapabilityPolicy.inspectManifest(rawObj, declared)
            return@withContext when (decision) {
                is CapabilityPolicy.PolicyDecision.BlockedUiOnly ->
                    DetectionResult.BlockedUiOnly(manifest.name.ifBlank { manifest.id })
                is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly ->
                    DetectionResult.BlockedAudioFxOnly(manifest.name.ifBlank { manifest.id })
                is CapabilityPolicy.PolicyDecision.Allowed -> {
                    DetectionResult.ReadyMochyCode(
                        id = manifest.id.ifBlank { inspected.packageName },
                        name = manifest.name.ifBlank { manifest.id },
                        version = manifest.version.ifBlank { "1.0" },
                        author = manifest.author,
                        description = manifest.description,
                        manifestJson = manifestJson,
                        zipUri = uri,
                        inspectedApk = inspected,
                        capabilities = decision.activeCapabilities,
                        strippedUi = decision.strippedUi,
                        strippedAudioFx = decision.strippedAudioFx,
                    )
                }
            }
        }

        val serviceUrl = manifest.url?.takeIf { ModuleUrlGuard.isSafeRemoteUrl(it) }
        if (serviceUrl != null) {
            return@withContext classifyHttpManifest(HttpAddonClient.normalizeBase(serviceUrl), manifestJson, manifest, rawObj)
        }

        val declared = if (manifest.resourceNames.isEmpty() && rawObj.keys.any { it in CapabilityPolicy.UI_MANIFEST_KEYS || it == "audio" }) {
            emptySet()
        } else {
            manifest.declaredCapabilities
        }
        val decision = CapabilityPolicy.inspectManifest(rawObj, declared)
        return@withContext when (decision) {
            is CapabilityPolicy.PolicyDecision.BlockedUiOnly ->
                DetectionResult.BlockedUiOnly(manifest.name.ifBlank { manifest.id })
            is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly ->
                DetectionResult.BlockedAudioFxOnly(manifest.name.ifBlank { manifest.id })
            else -> DetectionResult.Unsupported("Archive has no executable code or service URL")
        }
    }

    internal fun classifyHttpManifest(
        baseUrl: String,
        manifestJson: String,
        preParsed: HttpAddonManifest? = null,
        preObj: JsonObject? = null,
    ): DetectionResult {
        val (manifest, rawObj) = if (preParsed != null && preObj != null) {
            preParsed to preObj
        } else {
            HttpAddonManifest.parse(manifestJson)
                ?: return DetectionResult.Unsupported("Invalid manifest JSON")
        }

        val declared = if (manifest.resourceNames.isEmpty() && rawObj.keys.any { it in CapabilityPolicy.UI_MANIFEST_KEYS || it == "audio" }) {
            emptySet()
        } else {
            manifest.declaredCapabilities
        }
        val decision = CapabilityPolicy.inspectManifest(rawObj, declared)
        return when (decision) {
            is CapabilityPolicy.PolicyDecision.BlockedUiOnly ->
                DetectionResult.BlockedUiOnly(manifest.name.ifBlank { manifest.id })
            is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly ->
                DetectionResult.BlockedAudioFxOnly(manifest.name.ifBlank { manifest.id })
            is CapabilityPolicy.PolicyDecision.Allowed -> {
                val ecosystem = if (
                    ModuleCapability.LYRICS in decision.activeCapabilities ||
                    ModuleCapability.METADATA in decision.activeCapabilities ||
                    decision.strippedUi != null
                ) {
                    ModuleEcosystem.MOCHY_WEB
                } else {
                    ModuleEcosystem.BITCHORD_ADDON
                }
                val id = HttpAddonManifest.stableId(baseUrl, manifest)
                val name = manifest.name.ifBlank {
                    runCatching { java.net.URI(baseUrl).host }.getOrNull().orEmpty().ifBlank { id }
                }
                DetectionResult.ReadyHttp(
                    id = id,
                    name = name,
                    version = manifest.version.ifBlank { "1.0" },
                    author = manifest.author,
                    description = manifest.description,
                    baseUrl = baseUrl,
                    manifestJson = manifestJson,
                    manifest = manifest,
                    capabilities = decision.activeCapabilities,
                    strippedUi = decision.strippedUi,
                    strippedAudioFx = decision.strippedAudioFx,
                    ecosystem = ecosystem,
                    bitchordAuthRequired = manifest.requiresBitChordAuth,
                )
            }
        }
    }

    private fun looksLikeHtmlWebsite(body: String): Boolean {
        val head = body.trimStart().take(64).lowercase()
        return head.startsWith("<!doctype html") || head.startsWith("<html")
    }
}
