/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.datastore.preferences.core.edit as dataStoreEdit
import app.vibra.modules.builtin.JioSaavnModule
import app.vibra.modules.http.HttpAddonManifest
import app.vibra.modules.http.HttpAddonModule
import app.vibra.modules.mochy.MochyBridgeAdapter
import app.vibra.modules.mochy.MochyDexLoader
import app.vibra.modules.mochy.MochyPlayerSkinParser
import app.vibra.modules.mochy.skin.MochySkinBundleStore
import app.vibra.modules.mochy.skin.MochySkinDslParser
import app.vibra.modules.mochy.skin.MochySkinSetting
import app.vibra.modules.mochy.skin.MochySkinSettingKind
import app.vibra.modules.mochy.skin.MochySkinSettingsStore
import app.vibra.modules.quickjs.QuickJsModuleAdapter
import app.vibra.modules.quickjs.QuickJsPool
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.ModuleVault
import app.vibra.ui.player.PlayerStyleSpec
import moe.rukamori.archivetune.constants.EnableMochyPlayerModsKey
import moe.rukamori.archivetune.constants.PlayerStyle
import moe.rukamori.archivetune.constants.PlayerStyleKey
import moe.rukamori.archivetune.utils.dataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

data class InstalledModuleEntry(
    val module: ExternalModule,
    val origin: ModuleOrigin,
    val enabled: Boolean,
    val picks: Map<String, String>,
    val fieldValues: Map<String, String>,
    val health: ModuleHealth,
    val uiStripped: Boolean,
    val audioFxStripped: Boolean,
    val certSha256: String? = null,
    val addedAtMs: Long = 0L,
) {
    val id: String get() = module.info.id
    val isActiveAudio: Boolean get() = enabled && ModuleCapability.AUDIO_SOURCE in module.capabilities && health.isUsable
    val isActiveLyrics: Boolean get() = enabled && ModuleCapability.LYRICS in module.capabilities && health.isUsable
    val isActiveMetadata: Boolean get() = enabled && ModuleCapability.METADATA in module.capabilities && health.isUsable
    val isActiveSkin: Boolean get() = enabled && ModuleCapability.PLAYER_SKIN in module.capabilities && health.isUsable
}

/**
 * Central registry managing installed Mochy and BitChord external modules,
 * their priority order, per-module settings, and security metadata.
 */
@Singleton
class VibraModuleRegistry @Inject constructor(
    @ApplicationContext private val context: Context,
    private val baseHttpClient: OkHttpClient,
    private val uiExtensionSlot: UiExtensionSlot,
    private val audioFxSlot: AudioFxSlot,
) {
    private val prefs by lazy { context.getSharedPreferences("vibra_modules_meta", Context.MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val quickJsPool = QuickJsPool(baseHttpClient)
    private val skinSettingsStore: MochySkinSettingsStore?
        get() = (uiExtensionSlot as? VibraPlayerSkinRegistry)?.settingsStore

    private val _entries = MutableStateFlow<List<InstalledModuleEntry>>(emptyList())
    val entries: StateFlow<List<InstalledModuleEntry>> = _entries.asStateFlow()

    private val _playbackOrder = MutableStateFlow(listOf(YOUTUBE_ID))
    val playbackOrder: StateFlow<List<String>> = _playbackOrder.asStateFlow()

    private val _downloadOrder = MutableStateFlow(listOf(YOUTUBE_ID))
    val downloadOrder: StateFlow<List<String>> = _downloadOrder.asStateFlow()

    private val _youtubeEnabled = MutableStateFlow(true)
    val youtubeEnabled: StateFlow<Boolean> = _youtubeEnabled.asStateFlow()

    private val _separateDownloadOrder = MutableStateFlow(false)
    val separateDownloadOrder: StateFlow<Boolean> = _separateDownloadOrder.asStateFlow()

    private val _mochyPlayerModsEnabled = MutableStateFlow(false)
    val mochyPlayerModsEnabled: StateFlow<Boolean> = _mochyPlayerModsEnabled.asStateFlow()

    @Volatile
    private var loaded: MutableMap<String, LoadedRecord> = linkedMapOf()

    @Volatile
    var onLyricsChanged: (() -> Unit)? = null

    private data class LoadedRecord(
        val module: ExternalModule,
        val origin: ModuleOrigin,
        val uiStripped: Boolean,
        val audioFxStripped: Boolean,
        val certSha256: String? = null,
        val addedAtMs: Long = 0L,
        val defaultEnabled: Boolean = true,
    )

    init {
        scope.launch {
            _playbackOrder.value = readOrder(KEY_PLAYBACK_ORDER)
            _downloadOrder.value = readOrder(KEY_DOWNLOAD_ORDER)
            _youtubeEnabled.value = prefs.getBoolean(KEY_YOUTUBE_ENABLED, true)
            _separateDownloadOrder.value = prefs.getBoolean(KEY_SEPARATE_DL_ORDER, false)

            val initialBeta =
                runCatching { context.dataStore.data.first()[EnableMochyPlayerModsKey] ?: false }
                    .getOrDefault(false)
            _mochyPlayerModsEnabled.value = initialBeta
            (uiExtensionSlot as? VibraPlayerSkinRegistry)?.setBetaEnabled(initialBeta)
            if (!initialBeta) {
                resetActiveMochyPlayerStyleIfNeeded()
            }
            skinSettingsStore?.ensureHydrated()
            loadAll(initialBeta)
            refreshAll()

            launch {
                context.dataStore.data
                    .map { it[EnableMochyPlayerModsKey] ?: false }
                    .distinctUntilChanged()
                    .collect { betaEnabled ->
                        val changed = _mochyPlayerModsEnabled.value != betaEnabled
                        _mochyPlayerModsEnabled.value = betaEnabled
                        (uiExtensionSlot as? VibraPlayerSkinRegistry)?.setBetaEnabled(betaEnabled)
                        if (!betaEnabled) {
                            disableAllPlayerSkinModules()
                            resetActiveMochyPlayerStyleIfNeeded()
                        }
                        if (changed || !betaEnabled) {
                            refreshAll()
                        }
                    }
            }

            skinSettingsStore?.allSettings?.collect {
                if (loaded.values.any { it.module is DeclarativePlayerSkinModule }) {
                    refreshAll()
                }
            }
        }
    }

    fun entry(id: String): InstalledModuleEntry? = _entries.value.firstOrNull { it.id == id }

    fun activeLyricsModules(): List<Pair<String, LyricsCapability>> =
        _entries.value.filter { it.isActiveLyrics }
            .mapNotNull { e -> (e.module as? LyricsCapability)?.let { e.module.info.name to it } }

    fun activeMetadataModules(): List<MetadataCapability> =
        _entries.value.filter { it.isActiveMetadata }
            .mapNotNull { it.module as? MetadataCapability }

    fun hasActiveAudioModules(): Boolean =
        _entries.value.any { it.enabled && ModuleCapability.AUDIO_SOURCE in it.module.capabilities }

    suspend fun inspectUrl(url: String): FormatDetector.DetectionResult =
        FormatDetector.inspectUrl(context, baseHttpClient, url)

    suspend fun inspectZip(uri: Uri): FormatDetector.DetectionResult =
        FormatDetector.inspectZip(context, uri)

    suspend fun install(detection: FormatDetector.DetectionResult): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            when (detection) {
                is FormatDetector.DetectionResult.ReadyHttp -> installHttp(detection)
                is FormatDetector.DetectionResult.ReadyQuickJsIndex -> installQuickJs(detection)
                is FormatDetector.DetectionResult.ReadyMochyCode -> installMochyCode(detection)
                is FormatDetector.DetectionResult.ReadyPlayerSkin -> installPlayerSkin(detection)
                is FormatDetector.DetectionResult.BlockedUiOnly ->
                    error("Modules that only modify the interface are blocked in vibra")
                is FormatDetector.DetectionResult.BlockedAudioFxOnly ->
                    error("Audio DSP effect modules are not supported in this version")
                is FormatDetector.DetectionResult.Unsupported ->
                    error(detection.reason)
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val isSkinOnly = synchronized(this) { loaded[id]?.module is DeclarativePlayerSkinModule }
        val effectiveEnabled = if (isSkinOnly && !_mochyPlayerModsEnabled.value) false else enabled
        prefs.edit { putBoolean("enabled_$id", effectiveEnabled) }
        uiExtensionSlot.setModuleEnabled(id, effectiveEnabled)
        refreshAll()
    }

    fun setYouTubeEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_YOUTUBE_ENABLED, enabled) }
        _youtubeEnabled.value = enabled
    }

    fun setSeparateDownloadOrder(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SEPARATE_DL_ORDER, enabled) }
        _separateDownloadOrder.value = enabled
    }

    fun setPlaybackOrder(ids: List<String>) {
        val full = (ids + YOUTUBE_ID).distinct()
        prefs.edit { putString(KEY_PLAYBACK_ORDER, full.joinToString(",")) }
        _playbackOrder.value = full
    }

    fun setDownloadOrder(ids: List<String>) {
        val full = (ids + YOUTUBE_ID).distinct()
        prefs.edit { putString(KEY_DOWNLOAD_ORDER, full.joinToString(",")) }
        _downloadOrder.value = full
    }

    fun setPick(id: String, choiceId: String, optionId: String) {
        prefs.edit { putString("pick_${id}_$choiceId", optionId) }
        refreshAll()
    }

    fun setField(id: String, fieldId: String, value: String) {
        val mod = loaded[id]?.module
        if (mod is DeclarativePlayerSkinModule && skinSettingsStore != null) {
            skinSettingsStore?.setSetting(id, fieldId, value)
        } else {
            prefs.edit { putString("field_${id}_$fieldId", value) }
        }
        mod?.onFieldsChanged(readFields(id, mod))
        refreshAll()
    }

    suspend fun verifyHealth(id: String): ModuleHealth = withContext(Dispatchers.IO) {
        val mod = loaded[id]?.module ?: return@withContext ModuleHealth.Rejected("Not installed")
        val h = mod.verifyHealth()
        refreshAll()
        h
    }

    fun remove(id: String) {
        val record = synchronized(this) {
            val existing = loaded[id] ?: return
            if (!isRemovableOrigin(existing.origin)) return
            loaded.remove(id)
        }
        record?.module?.close()
        uiExtensionSlot.unregister(id)
        MochySkinBundleStore.deleteBundle(context, id)
        skinSettingsStore?.clearModule(id)
        val safeModId = MochyPlayerSkinParser.sanitizeId(id)
        scope.launch {
            runCatching {
                context.dataStore.dataStoreEdit { prefs ->
                    val activeStyle = prefs[PlayerStyleKey] ?: return@dataStoreEdit
                    if (activeStyle.startsWith("${PlayerStyleSpec.MOCHY_PREFIX}$id:") ||
                        (safeModId.isNotEmpty() && activeStyle.startsWith("${PlayerStyleSpec.MOCHY_PREFIX}$safeModId:"))
                    ) {
                        prefs[PlayerStyleKey] = PlayerStyle.VIBRA.name
                    }
                }
            }
        }
        if (record?.origin is ModuleOrigin.MochyCodeZip) {
            val folder = readSavedList(KEY_CODE_LIST)
                .firstOrNull { it.optString("id") == id }
                ?.optString("folder")
            folder?.let { MochyDexLoader.delete(context, it) }
        }
        ModuleVault.open(context, id).clear()
        prefs.edit {
            putString(KEY_HTTP_LIST, JSONArray(readSavedList(KEY_HTTP_LIST).filter { it.optString("id") != id }).toString())
            putString(KEY_QJS_LIST, JSONArray(readSavedList(KEY_QJS_LIST).filter { it.optString("id") != id }).toString())
            putString(KEY_CODE_LIST, JSONArray(readSavedList(KEY_CODE_LIST).filter { it.optString("id") != id }).toString())
            putString(KEY_SKIN_LIST, JSONArray(readSavedList(KEY_SKIN_LIST).filter { it.optString("id") != id }).toString())
            remove("enabled_$id")
            remove("added_$id")
        }
        setPlaybackOrder(_playbackOrder.value.filter { it != id })
        setDownloadOrder(_downloadOrder.value.filter { it != id })
        refreshAll()
    }

    fun refreshAll() {
        val snapshot = synchronized(this) { loaded.values.toList() }
        val betaEnabled = _mochyPlayerModsEnabled.value
        val list = snapshot.map { record ->
            val mod = record.module
            val id = mod.info.id
            val savedEnabled = if (prefs.contains("enabled_$id")) prefs.getBoolean("enabled_$id", record.defaultEnabled) else null
            val rawEnabled = resolveInitialEnabled(savedEnabled, record.origin, record.defaultEnabled)
            val enabled = if (mod is DeclarativePlayerSkinModule && !betaEnabled) false else rawEnabled
            val picks = readPicks(id, mod)
            val fields = readFields(id, mod)
            InstalledModuleEntry(
                module = mod,
                origin = record.origin,
                enabled = enabled,
                picks = picks,
                fieldValues = fields,
                health = mod.health(),
                uiStripped = record.uiStripped,
                audioFxStripped = record.audioFxStripped,
                certSha256 = record.certSha256,
                addedAtMs = record.addedAtMs,
            )
        }
        _entries.value = list
        slotNewAudioModules(list)
        onLyricsChanged?.invoke()
    }

    private fun installHttp(d: FormatDetector.DetectionResult.ReadyHttp): String {
        if (d.id in BUILT_IN_MODULE_IDS) error("Cannot overwrite built-in module ${d.id}")
        val now = System.currentTimeMillis()
        val info = ExternalModuleInfo(
            id = d.id,
            name = d.name,
            version = d.version,
            description = d.description,
            ecosystem = d.ecosystem,
            author = d.author,
            iconUrl = d.manifest.icon?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
            bannerUrl = d.manifest.banner?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
        )
        val module = HttpAddonModule(
            context = context,
            info = info,
            manifest = d.manifest,
            capabilities = d.capabilities,
            baseUrl = d.baseUrl,
            httpClient = baseHttpClient,
        )
        val uiStripped = d.strippedUi?.hasIgnoredOrBlockedUi == true
        registerStrippedExtensions(d.id, d.strippedUi, d.strippedAudioFx, enabled = true)
        module.onFieldsChanged(readFields(d.id, module))

        val saved = readSavedList(KEY_HTTP_LIST).filter { it.optString("id") != d.id }
        val item = JSONObject()
            .put("id", d.id)
            .put("baseUrl", d.baseUrl)
            .put("manifest", d.manifestJson)
            .put("uiStripped", uiStripped)
            .put("fxStripped", d.strippedAudioFx != null)
        synchronized(this) {
            prefs.edit {
                putString(KEY_HTTP_LIST, JSONArray(saved + item).toString())
                if (!prefs.contains("added_${d.id}")) putLong("added_${d.id}", now)
                putBoolean("enabled_${d.id}", true)
            }
            loaded[d.id]?.module?.close()
            loaded[d.id] = LoadedRecord(
                module = module,
                origin = ModuleOrigin.WebUrl(d.baseUrl),
                uiStripped = uiStripped,
                audioFxStripped = d.strippedAudioFx != null,
                addedAtMs = prefs.getLong("added_${d.id}", now),
            )
        }
        refreshAll()
        return d.id
    }

    private fun installPlayerSkin(d: FormatDetector.DetectionResult.ReadyPlayerSkin): String {
        if (d.id in BUILT_IN_MODULE_IDS) error("Cannot overwrite built-in module ${d.id}")
        if (d.skins.isEmpty()) error("No valid declarative player skins found in ${d.name}")
        val now = System.currentTimeMillis()
        val safeIcon = d.iconUrl?.takeIf(ModuleUrlGuard::isSafeRemoteUrl)
        val safeBanner = d.bannerUrl?.takeIf(ModuleUrlGuard::isSafeRemoteUrl)

        // Extract ZIP assets (manifest.json, fonts, images, shaders) into private sandboxed bundle
        // immediately while ephemeral SAF permissions are active, or save manifest.json for HTTP skins.
        val extractedBundle =
            if (d.zipUri != null) {
                val extracted = MochySkinBundleStore.installFromZip(context, d.id, d.zipUri, d.zipRoot)
                if (d.gitHubSource != null && d.zipUri.scheme == "file") {
                    d.zipUri.path?.let { runCatching { java.io.File(it).delete() } }
                }
                extracted ?: error("Failed to extract player skin archive for ${d.name}")
            } else {
                MochySkinBundleStore.installManifestOnly(context, d.id, d.manifestJson)
                    ?: error("Failed to store player skin manifest for ${d.name}")
            }
        val dslDoc =
            MochySkinBundleStore.loadManifestJson(context, d.id)?.let { raw ->
                MochySkinDslParser.parseJson(d.id, raw, extractedBundle.bundleDir.path)
            }
        val skinFields = dslDoc?.settings?.map(::toModuleField).orEmpty()

        val info = ExternalModuleInfo(
            id = d.id,
            name = d.name,
            version = d.version,
            description = d.description,
            ecosystem = ModuleEcosystem.MOCHY_SKIN,
            author = d.author,
            sourceUrl = d.sourceUrl,
            iconUrl = safeIcon,
            bannerUrl = safeBanner,
        )
        val uiExt = DeclaredUiExtension(
            hasLook = false,
            hasSkinManifest = true,
            hasSurfaceBridge = false,
            playerSkins = d.skins,
            ignoredFeatures = d.ignoredFeatures,
            rejectedSurfaceCount = d.rejectedSurfaceCount,
        )
        val module = DeclarativePlayerSkinModule(
            info = info,
            skins = d.skins,
            ignoredFeatures = d.ignoredFeatures,
            fields = skinFields,
        )
        val betaEnabled = _mochyPlayerModsEnabled.value
        registerStrippedExtensions(d.id, uiExt, null, enabled = betaEnabled)

        val saved = readSavedList(KEY_SKIN_LIST).filter { it.optString("id") != d.id }
        // Store compact sanitized specs (~400 B/skin) rather than raw 200+ KB manifest JSON in SharedPreferences.
        val entry = JSONObject()
            .put("id", d.id)
            .put("name", d.name)
            .put("version", d.version)
            .put("description", d.description)
            .put("skinsJson", VibraPlayerSkinRegistry.encodeSpecsJson(d.skins, d.id))
            .put("ignoredFeatures", JSONArray(d.ignoredFeatures.toList()))
            .put("rejectedSurfaceCount", d.rejectedSurfaceCount)
        d.author?.let { entry.put("author", it) }
        d.sourceUrl?.let { entry.put("sourceUrl", it) }
        d.zipFileName?.let { entry.put("fileName", it) }
        safeIcon?.let { entry.put("iconUrl", it) }
        safeBanner?.let { entry.put("bannerUrl", it) }
        d.gitHubSource?.let { gh ->
            entry.put("ghOwner", gh.owner).put("ghRepo", gh.repo).put("ghTag", gh.tag)
        }
        val origin =
            d.gitHubSource
                ?: d.sourceUrl?.let { ModuleOrigin.WebUrl(it) }
                ?: ModuleOrigin.MochySkinZip(d.zipFileName ?: "skin.mochyymodule.zip")

        synchronized(this) {
            prefs.edit {
                putString(KEY_SKIN_LIST, JSONArray(saved + entry).toString())
                if (!prefs.contains("added_${d.id}")) putLong("added_${d.id}", now)
                putBoolean("enabled_${d.id}", betaEnabled)
            }
            loaded[d.id]?.module?.close()
            loaded[d.id] = LoadedRecord(
                module = module,
                origin = origin,
                uiStripped = uiExt.hasIgnoredOrBlockedUi,
                audioFxStripped = false,
                addedAtMs = prefs.getLong("added_${d.id}", now),
                defaultEnabled = betaEnabled,
            )
        }
        refreshAll()
        return d.id
    }

    private fun installQuickJs(d: FormatDetector.DetectionResult.ReadyQuickJsIndex): String {
        if (d.id in BUILT_IN_MODULE_IDS) error("Cannot overwrite built-in module ${d.id}")
        val now = System.currentTimeMillis()
        val info = ExternalModuleInfo(
            id = d.id,
            name = d.name,
            version = "1.0",
            description = "${d.moduleCount} QuickJS modules",
            ecosystem = ModuleEcosystem.BITCHORD_QUICKJS,
        )
        val module = QuickJsModuleAdapter(info, d.indexUrl, baseHttpClient, quickJsPool)
        val saved = readSavedList(KEY_QJS_LIST).filter { it.optString("id") != d.id }
        val item = JSONObject()
            .put("id", d.id)
            .put("name", d.name)
            .put("indexUrl", d.indexUrl)
        synchronized(this) {
            prefs.edit {
                putString(KEY_QJS_LIST, JSONArray(saved + item).toString())
                if (!prefs.contains("added_${d.id}")) putLong("added_${d.id}", now)
                putBoolean("enabled_${d.id}", true)
            }
            loaded[d.id]?.module?.close()
            loaded[d.id] = LoadedRecord(
                module = module,
                origin = ModuleOrigin.QuickJsIndex(d.indexUrl),
                uiStripped = false,
                audioFxStripped = false,
                addedAtMs = prefs.getLong("added_${d.id}", now),
            )
        }
        refreshAll()
        return d.id
    }

    private fun installMochyCode(d: FormatDetector.DetectionResult.ReadyMochyCode): String {
        if (d.id in BUILT_IN_MODULE_IDS) error("Cannot overwrite built-in module ${d.id}")
        val now = System.currentTimeMillis()
        // Enforce TOFU certificate pinning if an existing module with the same ID is being updated.
        val existingPin = readSavedList(KEY_CODE_LIST)
            .firstOrNull { it.optString("id") == d.id }
            ?.optString("certSha256")
            ?.takeIf { it.isNotBlank() }
        if (existingPin != null && !existingPin.equals(d.inspectedApk.certSha256, ignoreCase = true)) {
            error("Signing certificate mismatch for existing module ${d.name}")
        }

        val installed = MochyDexLoader.install(context, d.id, d.inspectedApk, expectedId = null)
            ?: error("Could not load module.apk")
        val modId = installed.opened.info.id
        if (modId in BUILT_IN_MODULE_IDS) {
            installed.bridge.close()
            MochyDexLoader.delete(context, installed.folder)
            error("Cannot overwrite built-in module $modId")
        }
        val parsed = HttpAddonManifest.parse(d.manifestJson)
        val policy = CapabilityPolicy.inspectManifest(
            root = parsed?.second,
            declaredCapabilities = installed.opened.rawCapabilities,
            hasSurfaceBridge = installed.hasSurfaceBridge,
            moduleId = modId,
            moduleName = installed.opened.info.name.ifBlank { d.name },
            author = installed.opened.info.author ?: d.author,
            rawByteSize = d.manifestJson.toByteArray(Charsets.UTF_8).size,
        )
        val activeCaps = when (policy) {
            is CapabilityPolicy.PolicyDecision.Allowed -> policy.activeCapabilities
            is CapabilityPolicy.PolicyDecision.BlockedUiOnly,
            is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly -> {
                installed.bridge.close()
                MochyDexLoader.delete(context, installed.folder)
                error("Module only provides blocked UI or AudioFX features")
            }
        }
        // Defense-in-depth: never execute native DEX bytecode unless at least one backend capability is active.
        if (activeCaps.none { it in CapabilityPolicy.BACKEND_CAPABILITIES }) {
            installed.bridge.close()
            MochyDexLoader.delete(context, installed.folder)
            error("Skin-only modules cannot run native executable code")
        }
        val uiStripped = policy.strippedUi?.hasIgnoredOrBlockedUi == true
        registerStrippedExtensions(modId, policy.strippedUi, policy.strippedAudioFx, enabled = true)

        val vault = ModuleVault.open(context, modId)
        val adapter = MochyBridgeAdapter(context, installed.bridge, installed.opened, activeCaps, baseHttpClient, vault)
        adapter.onFieldsChanged(readFields(modId, adapter))

        val saved = readSavedList(KEY_CODE_LIST).filter { it.optString("id") != modId }
        val entry = JSONObject()
            .put("id", modId)
            .put("folder", installed.folder)
            .put("manifest", d.manifestJson)
            .put("certSha256", installed.certSha256)
            .put("entryClass", d.inspectedApk.entryClass)
            .put("fileName", d.zipUri.lastPathSegment ?: "module.mochyymodule.zip")
            .put("uiStripped", uiStripped)
            .put("fxStripped", policy.strippedAudioFx != null)
        d.gitHubSource?.let { gh ->
            entry.put("ghOwner", gh.owner).put("ghRepo", gh.repo).put("ghTag", gh.tag)
        }
        val origin = d.gitHubSource ?: ModuleOrigin.MochyCodeZip(
            fileName = entry.optString("fileName"),
            certSha256 = installed.certSha256,
        )

        synchronized(this) {
            prefs.edit {
                putString(KEY_CODE_LIST, JSONArray(saved + entry).toString())
                if (!prefs.contains("added_$modId")) putLong("added_$modId", now)
                putBoolean("enabled_$modId", true)
            }
            loaded[modId]?.module?.close()
            loaded[modId] = LoadedRecord(
                module = adapter,
                origin = origin,
                uiStripped = uiStripped,
                audioFxStripped = policy.strippedAudioFx != null,
                certSha256 = installed.certSha256,
                addedAtMs = prefs.getLong("added_$modId", now),
            )
        }
        refreshAll()
        return modId
    }

    private fun loadAll(betaPlayerModsEnabled: Boolean) {
        val next = linkedMapOf<String, LoadedRecord>()

        readSavedList(KEY_HTTP_LIST).forEach { obj ->
            runCatching {
                val baseUrl = obj.optString("baseUrl")
                val manifestJson = obj.optString("manifest")
                val det = FormatDetector.classifyHttpManifest(baseUrl, manifestJson)
                if (det is FormatDetector.DetectionResult.ReadyHttp && det.id !in BUILT_IN_MODULE_IDS) {
                    val info = ExternalModuleInfo(
                        id = det.id,
                        name = det.name,
                        version = det.version,
                        description = det.description,
                        ecosystem = det.ecosystem,
                        author = det.author,
                        iconUrl = det.manifest.icon?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                        bannerUrl = det.manifest.banner?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                    )
                    val mod = HttpAddonModule(context, info, det.manifest, det.capabilities, det.baseUrl, baseHttpClient)
                    val savedEnabled = prefs.getBoolean("enabled_${det.id}", true)
                    val uiStripped = det.strippedUi?.hasIgnoredOrBlockedUi == true
                    registerStrippedExtensions(det.id, det.strippedUi, det.strippedAudioFx, enabled = savedEnabled)
                    mod.onFieldsChanged(readFields(det.id, mod))
                    next[det.id] = LoadedRecord(
                        module = mod,
                        origin = ModuleOrigin.WebUrl(baseUrl),
                        uiStripped = uiStripped,
                        audioFxStripped = obj.optBoolean("fxStripped", det.strippedAudioFx != null),
                        addedAtMs = prefs.getLong("added_${det.id}", 0L),
                    )
                }
            }.onFailure { Timber.tag(TAG).w(it, "Failed to restore HTTP module") }
        }

        readSavedList(KEY_QJS_LIST).forEach { obj ->
            runCatching {
                val id = obj.optString("id")
                val name = obj.optString("name")
                val indexUrl = obj.optString("indexUrl")
                if (id.isNotBlank() && indexUrl.isNotBlank() && id !in BUILT_IN_MODULE_IDS) {
                    val info = ExternalModuleInfo(id, name.ifBlank { id }, "1.0", "", ModuleEcosystem.BITCHORD_QUICKJS)
                    val mod = QuickJsModuleAdapter(info, indexUrl, baseHttpClient, quickJsPool)
                    next[id] = LoadedRecord(mod, ModuleOrigin.QuickJsIndex(indexUrl), false, false, addedAtMs = prefs.getLong("added_$id", 0L))
                }
            }.onFailure { Timber.tag(TAG).w(it, "Failed to restore QuickJS index") }
        }

        val savedCode = readSavedList(KEY_CODE_LIST)
        MochyDexLoader.tidy(context, savedCode.map { it.optString("folder") }.toSet())
        savedCode.forEach { obj ->
            runCatching {
                val folder = obj.optString("folder")
                val pin = obj.optString("certSha256").takeIf { it.isNotBlank() }
                val savedEntryClass = obj.optString("entryClass").takeIf { it.isNotBlank() }
                val loadedDex = MochyDexLoader.load(context, folder, pin, fallbackEntryClass = savedEntryClass) ?: return@forEach
                val manifestJson = obj.optString("manifest")
                val parsed = HttpAddonManifest.parse(manifestJson)
                val id = loadedDex.opened.info.id
                if (id in BUILT_IN_MODULE_IDS) {
                    loadedDex.bridge.close()
                    return@forEach
                }
                val policy = CapabilityPolicy.inspectManifest(
                    root = parsed?.second,
                    declaredCapabilities = loadedDex.opened.rawCapabilities,
                    hasSurfaceBridge = loadedDex.hasSurfaceBridge,
                    moduleId = id,
                    moduleName = loadedDex.opened.info.name.ifBlank { id },
                    author = loadedDex.opened.info.author,
                    rawByteSize = manifestJson.toByteArray(Charsets.UTF_8).size,
                )
                if (policy !is CapabilityPolicy.PolicyDecision.Allowed ||
                    policy.activeCapabilities.none { it in CapabilityPolicy.BACKEND_CAPABILITIES }
                ) {
                    loadedDex.bridge.close()
                    return@forEach
                }
                val savedEnabled = prefs.getBoolean("enabled_$id", true)
                val uiStripped = policy.strippedUi?.hasIgnoredOrBlockedUi == true
                registerStrippedExtensions(id, policy.strippedUi, policy.strippedAudioFx, enabled = savedEnabled)
                val vault = ModuleVault.open(context, id)
                val adapter = MochyBridgeAdapter(context, loadedDex.bridge, loadedDex.opened, policy.activeCapabilities, baseHttpClient, vault)
                adapter.onFieldsChanged(readFields(id, adapter))
                val ghOwner = obj.optString("ghOwner")
                val origin = if (ghOwner.isNotBlank()) {
                    ModuleOrigin.GitHubRelease(ghOwner, obj.optString("ghRepo"), obj.optString("ghTag"))
                } else {
                    ModuleOrigin.MochyCodeZip(obj.optString("fileName"), loadedDex.certSha256)
                }
                next[id] = LoadedRecord(
                    module = adapter,
                    origin = origin,
                    uiStripped = uiStripped,
                    audioFxStripped = policy.strippedAudioFx != null,
                    certSha256 = loadedDex.certSha256,
                    addedAtMs = prefs.getLong("added_$id", 0L),
                )
            }.onFailure { Timber.tag(TAG).w(it, "Failed to restore Mochy code module") }
        }

        readSavedList(KEY_SKIN_LIST).forEach { obj ->
            runCatching {
                val id = obj.optString("id").takeIf { it.isNotBlank() && it !in BUILT_IN_MODULE_IDS } ?: return@forEach
                val compactSkinsRaw = obj.optString("skinsJson")
                val name: String
                val version: String
                val description: String
                val author: String?
                val uiExt: DeclaredUiExtension
                val iconRaw: String
                val bannerRaw: String

                if (compactSkinsRaw.isNotBlank()) {
                    val decodedSkins = VibraPlayerSkinRegistry.decodeSpecsJson(compactSkinsRaw, id)
                    if (decodedSkins.isEmpty()) return@forEach
                    val ignoredArr = obj.optJSONArray("ignoredFeatures")
                    val ignoredSet =
                        buildSet {
                            if (ignoredArr != null) {
                                for (i in 0 until ignoredArr.length()) {
                                    ignoredArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                                }
                            }
                        }
                    name = obj.optString("name").ifBlank { id }
                    version = obj.optString("version").ifBlank { "1.0" }
                    description = obj.optString("description")
                    author = obj.optString("author").ifBlank { null }
                    iconRaw = obj.optString("iconUrl")
                    bannerRaw = obj.optString("bannerUrl")
                    uiExt =
                        DeclaredUiExtension(
                            hasLook = false,
                            hasSkinManifest = true,
                            hasSurfaceBridge = false,
                            playerSkins = decodedSkins,
                            ignoredFeatures = ignoredSet,
                            rejectedSurfaceCount = obj.optInt("rejectedSurfaceCount", 0),
                        )
                } else {
                    val manifestJson = obj.optString("manifest")
                    val parsed = HttpAddonManifest.parse(manifestJson) ?: return@forEach
                    val (manifest, rawObj) = parsed
                    name = obj.optString("name").ifBlank { manifest.name.ifBlank { id } }
                    version = obj.optString("version").ifBlank { manifest.version.ifBlank { "1.0" } }
                    description = obj.optString("description").ifBlank { manifest.description }
                    author = obj.optString("author").ifBlank { manifest.author.orEmpty() }.ifBlank { null }
                    iconRaw = obj.optString("iconUrl").ifBlank { manifest.icon.orEmpty() }
                    bannerRaw = obj.optString("bannerUrl").ifBlank { manifest.banner.orEmpty() }
                    val policy = CapabilityPolicy.inspectManifest(
                        root = rawObj,
                        declaredCapabilities = emptySet(),
                        hasSurfaceBridge = false,
                        moduleId = id,
                        moduleName = name,
                        author = author,
                        rawByteSize = manifestJson.toByteArray(Charsets.UTF_8).size,
                    )
                    if (policy !is CapabilityPolicy.PolicyDecision.Allowed) return@forEach
                    uiExt = policy.strippedUi?.takeIf { it.hasDeclarativePlayerSkin } ?: return@forEach
                }

                val sourceUrl = obj.optString("sourceUrl").ifBlank { null }
                val iconUrl = iconRaw.takeIf(ModuleUrlGuard::isSafeRemoteUrl)
                val bannerUrl = bannerRaw.takeIf(ModuleUrlGuard::isSafeRemoteUrl)
                val info = ExternalModuleInfo(
                    id = id,
                    name = name,
                    version = version,
                    description = description,
                    ecosystem = ModuleEcosystem.MOCHY_SKIN,
                    author = author,
                    sourceUrl = sourceUrl,
                    iconUrl = iconUrl,
                    bannerUrl = bannerUrl,
                )
                val bundleManifest = MochySkinBundleStore.loadManifestJson(context, id)
                val restoredFields =
                    bundleManifest?.let { raw ->
                        MochySkinDslParser
                            .parseJson(id, raw, MochySkinBundleStore.bundleDir(context, id).path)
                            ?.settings
                            ?.map(::toModuleField)
                    }.orEmpty()
                val mod = DeclarativePlayerSkinModule(
                    info = info,
                    skins = uiExt.playerSkins,
                    ignoredFeatures = uiExt.ignoredFeatures,
                    fields = restoredFields,
                )
                val savedEnabled =
                    if (betaPlayerModsEnabled) {
                        prefs.getBoolean("enabled_$id", true)
                    } else {
                        if (prefs.getBoolean("enabled_$id", false)) {
                            prefs.edit { putBoolean("enabled_$id", false) }
                        }
                        false
                    }
                registerStrippedExtensions(id, uiExt, null, enabled = savedEnabled)
                val ghOwner = obj.optString("ghOwner")
                val origin = when {
                    ghOwner.isNotBlank() -> ModuleOrigin.GitHubRelease(ghOwner, obj.optString("ghRepo"), obj.optString("ghTag"))
                    sourceUrl != null -> ModuleOrigin.WebUrl(sourceUrl)
                    else -> ModuleOrigin.MochySkinZip(obj.optString("fileName").ifBlank { "skin.mochyymodule.zip" })
                }
                next[id] = LoadedRecord(
                    module = mod,
                    origin = origin,
                    uiStripped = uiExt.hasIgnoredOrBlockedUi,
                    audioFxStripped = false,
                    addedAtMs = prefs.getLong("added_$id", 0L),
                    defaultEnabled = false,
                )
            }.onFailure { Timber.tag(TAG).w(it, "Failed to restore Mochy skin module") }
        }

        registerBuiltInModules(next)

        val activeSkinBundleIds =
            next.values
                .asSequence()
                .filter { it.module is DeclarativePlayerSkinModule }
                .map { it.module.info.id }
                .toSet()
        MochySkinBundleStore.tidyBundles(context, activeSkinBundleIds)

        if (uiExtensionSlot.isEnabled) {
            uiExtensionSlot.reconcileModules(next.keys)
        }

        synchronized(this) { loaded = next }
    }

    private fun disableAllPlayerSkinModules() {
        val skinIds =
            synchronized(this) {
                loaded.values
                    .asSequence()
                    .filter { it.module is DeclarativePlayerSkinModule }
                    .map { it.module.info.id }
                    .toList()
            }
        if (skinIds.isEmpty()) return
        prefs.edit {
            for (id in skinIds) {
                putBoolean("enabled_$id", false)
            }
        }
        for (id in skinIds) {
            uiExtensionSlot.setModuleEnabled(id, false)
        }
    }

    private suspend fun resetActiveMochyPlayerStyleIfNeeded() {
        runCatching {
            context.dataStore.dataStoreEdit { dsPrefs ->
                val activeStyle = dsPrefs[PlayerStyleKey] ?: return@dataStoreEdit
                if (activeStyle.startsWith(PlayerStyleSpec.MOCHY_PREFIX)) {
                    dsPrefs[PlayerStyleKey] = PlayerStyle.VIBRA.name
                }
            }
        }
    }

    private fun registerBuiltInModules(target: MutableMap<String, LoadedRecord>) {
        val jioSaavn = JioSaavnModule(baseHttpClient)
        jioSaavn.onFieldsChanged(readFields(jioSaavn.info.id, jioSaavn))
        target.remove(jioSaavn.info.id)?.module?.close()
        target[jioSaavn.info.id] = LoadedRecord(
            module = jioSaavn,
            origin = ModuleOrigin.BuiltIn,
            uiStripped = false,
            audioFxStripped = false,
            defaultEnabled = false,
        )
    }

    private fun registerStrippedExtensions(
        id: String,
        ui: DeclaredUiExtension?,
        fx: DeclaredAudioFx?,
        enabled: Boolean = true,
    ) {
        if (uiExtensionSlot.isEnabled) {
            if (ui != null && ui.hasDeclarativePlayerSkin) {
                uiExtensionSlot.register(id, ui, enabled = enabled)
            } else {
                uiExtensionSlot.unregister(id)
            }
        }
        if (fx != null && audioFxSlot.isEnabled) audioFxSlot.register(id, fx)
    }

    private fun readPicks(id: String, mod: ExternalModule): Map<String, String> =
        mod.choices.mapNotNull { choice ->
            prefs.getString("pick_${id}_${choice.id}", null)?.let { choice.id to it }
        }.toMap()

    private fun readFields(id: String, mod: ExternalModule?): Map<String, String> {
        mod ?: return emptyMap()
        if (mod is DeclarativePlayerSkinModule) {
            val overrides = skinSettingsStore?.settingsFor(id).orEmpty()
            return mod.fields.associate { field ->
                field.id to (overrides[field.id] ?: field.default)
            }
        }
        return mod.fields.associate { field ->
            field.id to (prefs.getString("field_${id}_${field.id}", null) ?: field.default)
        }
    }

    private fun toModuleField(setting: MochySkinSetting): ModuleField =
        ModuleField(
            id = setting.key,
            label = setting.label,
            kind =
                when (setting.kind) {
                    MochySkinSettingKind.TOGGLE -> FieldKind.TOGGLE
                    MochySkinSettingKind.SLIDER -> FieldKind.SLIDER
                    MochySkinSettingKind.SELECT -> FieldKind.SELECT
                    MochySkinSettingKind.COLOR, MochySkinSettingKind.TEXT -> FieldKind.TEXT
                },
            options = setting.options.map { ModuleOption(id = it.value, label = it.label) },
            default = setting.defaultValue,
            description = setting.description,
            range =
                if (setting.minValue != null && setting.maxValue != null) {
                    FieldRange(start = setting.minValue, end = setting.maxValue, step = setting.step)
                } else {
                    null
                },
        )

    private fun readSavedList(key: String): List<JSONObject> = runCatching {
        val arr = JSONArray(prefs.getString(key, "[]"))
        (0 until arr.length()).map { arr.getJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun readOrder(key: String): List<String> {
        val raw = prefs.getString(key, null).orEmpty().split(',').filter { it.isNotBlank() }
        return (raw + YOUTUBE_ID).distinct()
    }

    private fun slotNewAudioModules(entries: List<InstalledModuleEntry>) {
        val audioIds = entries
            .filter { ModuleCapability.AUDIO_SOURCE in it.module.capabilities && shouldSlotAudioModule(it.origin, it.enabled) }
            .map { it.id }
        val updatedPlay = computeUpdatedOrder(_playbackOrder.value, audioIds)
        if (updatedPlay != _playbackOrder.value) {
            setPlaybackOrder(updatedPlay)
        }
        val updatedDl = computeUpdatedOrder(_downloadOrder.value, audioIds)
        if (updatedDl != _downloadOrder.value) {
            setDownloadOrder(updatedDl)
        }
    }

    companion object {
        private const val TAG = "VibraModuleRegistry"
        const val YOUTUBE_ID = "youtube"
        private val BUILT_IN_MODULE_IDS = setOf(JioSaavnModule.MODULE_ID)
        private const val KEY_HTTP_LIST = "http_modules"
        private const val KEY_QJS_LIST = "qjs_modules"
        private const val KEY_CODE_LIST = "code_modules"
        private const val KEY_SKIN_LIST = "skin_modules"
        private const val KEY_PLAYBACK_ORDER = "playback_order"
        private const val KEY_DOWNLOAD_ORDER = "download_order"
        private const val KEY_YOUTUBE_ENABLED = "youtube_enabled"
        private const val KEY_SEPARATE_DL_ORDER = "separate_download_order"

        internal fun resolveInitialEnabled(
            savedEnabled: Boolean?,
            origin: ModuleOrigin,
            defaultEnabled: Boolean,
        ): Boolean = savedEnabled ?: if (origin is ModuleOrigin.BuiltIn) false else defaultEnabled

        internal fun isRemovableOrigin(origin: ModuleOrigin): Boolean = origin !is ModuleOrigin.BuiltIn

        internal fun shouldSlotAudioModule(origin: ModuleOrigin, enabled: Boolean): Boolean =
            origin !is ModuleOrigin.BuiltIn || enabled

        internal fun computeUpdatedOrder(
            currentOrder: List<String>,
            eligibleAudioIds: List<String>,
            youtubeId: String = YOUTUBE_ID,
        ): List<String> {
            val missing = eligibleAudioIds.filter { it !in currentOrder }
            if (missing.isEmpty()) return currentOrder
            val ytIdx = currentOrder.indexOf(youtubeId).let { if (it < 0) currentOrder.size else it }
            return (currentOrder.take(ytIdx) + missing + currentOrder.drop(ytIdx) + youtubeId).distinct()
        }
    }
}
