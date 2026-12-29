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
import app.vibra.modules.mochy.MochyPlayerSkinParser
import app.vibra.modules.quickjs.SpineIndexParser
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.ui.player.PlayerStyleSpec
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

        data class ReadyPlayerSkin(
            val id: String,
            val name: String,
            val version: String,
            val author: String?,
            val description: String,
            val manifestJson: String,
            val skins: List<PlayerStyleSpec>,
            val ignoredFeatures: Set<String> = emptySet(),
            val rejectedSurfaceCount: Int = 0,
            val iconUrl: String? = null,
            val bannerUrl: String? = null,
            val sourceUrl: String? = null,
            val zipFileName: String? = null,
            val zipUri: Uri? = null,
            val zipRoot: String = "",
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
                    when (val zipResult = inspectZip(context, Uri.fromFile(outcome.file))) {
                        is DetectionResult.ReadyMochyCode ->
                            zipResult.copy(
                                gitHubSource = ModuleOrigin.GitHubRelease(repo.owner, repo.repo, outcome.tag),
                            )
                        is DetectionResult.ReadyPlayerSkin ->
                            zipResult.copy(
                                gitHubSource = ModuleOrigin.GitHubRelease(repo.owner, repo.repo, outcome.tag),
                            )
                        else -> zipResult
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
            runCatching {
                ModuleUrlGuard.fetchCappedText(
                    sandbox,
                    "detect",
                    trimmed,
                    maxBytes = MochyPlayerSkinParser.MAX_MANIFEST_BYTES,
                )
            }.getOrNull()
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
            ModuleUrlGuard.fetchCappedText(
                sandbox,
                "detect",
                manifestUrl,
                maxBytes = MochyPlayerSkinParser.MAX_MANIFEST_BYTES,
            )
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
        val declared =
            if (manifest.resourceNames.isEmpty() && rawObj.keys.any { it in CapabilityPolicy.UI_MANIFEST_KEYS || it == "audio" }) {
                emptySet()
            } else {
                manifest.declaredCapabilities
            }
        val rawByteSize = manifestJson.toByteArray(Charsets.UTF_8).size
        val zipFileName = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "skin.mochyymodule.zip"
        val zipBaseName = zipFileName.substringBeforeLast('.')
        val rawIdSource = manifest.resolvedId.ifBlank { manifest.name }.ifBlank { zipBaseName }
        val manifestId = MochyPlayerSkinParser.sanitizeId(rawIdSource).ifEmpty { "mochy-skin" }
        val manifestName = MochyPlayerSkinParser.sanitizeText(manifest.name.ifBlank { manifestId }, 40).ifEmpty { manifestId }
        val safeAuthor = manifest.author?.let { MochyPlayerSkinParser.sanitizeText(it, 40) }?.takeIf { it.isNotEmpty() }
        val safeDescription = MochyPlayerSkinParser.sanitizeText(manifest.description, 240)

        val codePath = manifest.resolvedCode
        // Mochy Code modules often omit `resources` in manifest.json and declare AudioSource/Lyrics/Metadata
        // inside `module.apk`'s `adds` metadata. Evaluate pure-declarative policy BEFORE touching `module.apk`
        // whenever there is no `code` entry OR `resources` explicitly lists no backend capabilities.
        val canShortCircuitWithoutDex =
            codePath == null || (manifest.resourceNames.isNotEmpty() && declared.none { it in CapabilityPolicy.BACKEND_CAPABILITIES })
        if (canShortCircuitWithoutDex) {
            val preDecision =
                CapabilityPolicy.inspectManifest(
                    root = rawObj,
                    declaredCapabilities = declared,
                    hasSurfaceBridge = false,
                    moduleId = manifestId,
                    moduleName = manifestName,
                    author = safeAuthor,
                    rawByteSize = rawByteSize,
                )
            when (preDecision) {
                is CapabilityPolicy.PolicyDecision.BlockedUiOnly ->
                    return@withContext DetectionResult.BlockedUiOnly(manifestName)
                is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly ->
                    return@withContext DetectionResult.BlockedAudioFxOnly(manifestName)
                is CapabilityPolicy.PolicyDecision.Allowed -> {
                    val hasBackend = preDecision.activeCapabilities.any { it in CapabilityPolicy.BACKEND_CAPABILITIES }
                    val uiExt = preDecision.strippedUi
                    if (!hasBackend && ModuleCapability.PLAYER_SKIN in preDecision.activeCapabilities && uiExt != null && uiExt.hasDeclarativePlayerSkin) {
                        return@withContext DetectionResult.ReadyPlayerSkin(
                            id = manifestId,
                            name = manifestName,
                            version = MochyPlayerSkinParser.sanitizeText(manifest.version.ifBlank { "1.0" }, 24).ifEmpty { "1.0" },
                            author = safeAuthor,
                            description = safeDescription,
                            manifestJson = manifestJson,
                            skins = uiExt.playerSkins,
                            ignoredFeatures = uiExt.ignoredFeatures,
                            rejectedSurfaceCount = uiExt.rejectedSurfaceCount,
                            iconUrl = manifest.icon?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                            bannerUrl = manifest.banner?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                            zipFileName = zipFileName,
                            zipUri = uri,
                            zipRoot = root,
                        )
                    }
                }
            }
        }

        if (codePath != null) {
            val inspected = MochyDexLoader.extractAndInspectApk(context, uri, root + codePath, manifest.primaryEntryClass)
                ?: return@withContext DetectionResult.Unsupported("Missing or invalid module.apk inside archive")
            val finalId = MochyPlayerSkinParser.sanitizeId(manifest.resolvedId.ifBlank { inspected.packageName }).ifEmpty { "mochy-code" }
            val finalName = MochyPlayerSkinParser.sanitizeText(manifest.name.ifBlank { finalId }, 40).ifEmpty { finalId }
            // When `resources` is omitted on a code module, backend capabilities live in the APK and are
            // strictly re-verified against `CapabilityPolicy.BACKEND_CAPABILITIES` in `VibraModuleRegistry.installMochyCode`.
            val codeDeclared = if (manifest.resourceNames.isEmpty()) manifest.declaredCapabilities else declared
            val decision =
                CapabilityPolicy.inspectManifest(
                    root = rawObj,
                    declaredCapabilities = codeDeclared,
                    hasSurfaceBridge = false,
                    moduleId = finalId,
                    moduleName = finalName,
                    author = safeAuthor,
                    rawByteSize = rawByteSize,
                )
            return@withContext when (decision) {
                is CapabilityPolicy.PolicyDecision.BlockedUiOnly ->
                    DetectionResult.BlockedUiOnly(finalName)
                is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly ->
                    DetectionResult.BlockedAudioFxOnly(finalName)
                is CapabilityPolicy.PolicyDecision.Allowed -> {
                    DetectionResult.ReadyMochyCode(
                        id = finalId,
                        name = finalName,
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

        return@withContext DetectionResult.Unsupported("Archive has no executable code, service URL, or player skin")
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

        val id = HttpAddonManifest.stableId(baseUrl, manifest)
        val name = manifest.name.ifBlank {
            runCatching { java.net.URI(baseUrl).host }.getOrNull().orEmpty().ifBlank { id }
        }
        val declared = if (manifest.resourceNames.isEmpty() && rawObj.keys.any { it in CapabilityPolicy.UI_MANIFEST_KEYS || it == "audio" }) {
            emptySet()
        } else {
            manifest.declaredCapabilities
        }
        val decision =
            CapabilityPolicy.inspectManifest(
                root = rawObj,
                declaredCapabilities = declared,
                hasSurfaceBridge = false,
                moduleId = id,
                moduleName = name,
                author = manifest.author,
                rawByteSize = manifestJson.toByteArray(Charsets.UTF_8).size,
            )
        return when (decision) {
            is CapabilityPolicy.PolicyDecision.BlockedUiOnly ->
                DetectionResult.BlockedUiOnly(name)
            is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly ->
                DetectionResult.BlockedAudioFxOnly(name)
            is CapabilityPolicy.PolicyDecision.Allowed -> {
                val hasBackend = decision.activeCapabilities.any { it in CapabilityPolicy.BACKEND_CAPABILITIES }
                val uiExt = decision.strippedUi
                if (!hasBackend && ModuleCapability.PLAYER_SKIN in decision.activeCapabilities && uiExt != null && uiExt.hasDeclarativePlayerSkin) {
                    val safeSkinId = MochyPlayerSkinParser.sanitizeId(id).ifEmpty { "mochy-skin" }
                    val safeName = MochyPlayerSkinParser.sanitizeText(name, 40).ifEmpty { safeSkinId }
                    val safeAuthor = manifest.author?.let { MochyPlayerSkinParser.sanitizeText(it, 40) }?.takeIf { it.isNotEmpty() }
                    val safeDescription = MochyPlayerSkinParser.sanitizeText(manifest.description, 240)
                    return DetectionResult.ReadyPlayerSkin(
                        id = safeSkinId,
                        name = safeName,
                        version = MochyPlayerSkinParser.sanitizeText(manifest.version.ifBlank { "1.0" }, 24).ifEmpty { "1.0" },
                        author = safeAuthor,
                        description = safeDescription,
                        manifestJson = manifestJson,
                        skins = uiExt.playerSkins,
                        ignoredFeatures = uiExt.ignoredFeatures,
                        rejectedSurfaceCount = uiExt.rejectedSurfaceCount,
                        iconUrl = manifest.icon?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                        bannerUrl = manifest.banner?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                        sourceUrl = baseUrl,
                    )
                }
                val ecosystem = if (
                    ModuleCapability.LYRICS in decision.activeCapabilities ||
                    ModuleCapability.METADATA in decision.activeCapabilities ||
                    decision.strippedUi != null
                ) {
                    ModuleEcosystem.MOCHY_WEB
                } else {
                    ModuleEcosystem.BITCHORD_ADDON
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
