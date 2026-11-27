/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import app.vibra.modules.http.HttpAddonManifest
import app.vibra.modules.http.HttpAddonModule
import app.vibra.modules.mochy.MochyBridgeAdapter
import app.vibra.modules.mochy.MochyDexLoader
import app.vibra.modules.quickjs.QuickJsModuleAdapter
import app.vibra.modules.quickjs.QuickJsPool
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.ModuleVault
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private val prefs = context.getSharedPreferences("vibra_modules_meta", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val quickJsPool = QuickJsPool(baseHttpClient)

    private val _entries = MutableStateFlow<List<InstalledModuleEntry>>(emptyList())
    val entries: StateFlow<List<InstalledModuleEntry>> = _entries.asStateFlow()

    private val _playbackOrder = MutableStateFlow(readOrder(KEY_PLAYBACK_ORDER))
    val playbackOrder: StateFlow<List<String>> = _playbackOrder.asStateFlow()

    private val _downloadOrder = MutableStateFlow(readOrder(KEY_DOWNLOAD_ORDER))
    val downloadOrder: StateFlow<List<String>> = _downloadOrder.asStateFlow()

    private val _youtubeEnabled = MutableStateFlow(prefs.getBoolean(KEY_YOUTUBE_ENABLED, true))
    val youtubeEnabled: StateFlow<Boolean> = _youtubeEnabled.asStateFlow()

    private val _separateDownloadOrder = MutableStateFlow(prefs.getBoolean(KEY_SEPARATE_DL_ORDER, false))
    val separateDownloadOrder: StateFlow<Boolean> = _separateDownloadOrder.asStateFlow()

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
    )

    init {
        scope.launch {
            loadAll()
            refreshAll()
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
                is FormatDetector.DetectionResult.BlockedUiOnly ->
                    error("Modules that only modify the UI are blocked in vibra")
                is FormatDetector.DetectionResult.BlockedAudioFxOnly ->
                    error("Audio DSP effect modules are not supported in this version")
                is FormatDetector.DetectionResult.Unsupported ->
                    error(detection.reason)
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        prefs.edit { putBoolean("enabled_$id", enabled) }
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
        prefs.edit { putString("field_${id}_$fieldId", value) }
        loaded[id]?.module?.onFieldsChanged(readFields(id, loaded[id]?.module))
        refreshAll()
    }

    suspend fun verifyHealth(id: String): ModuleHealth = withContext(Dispatchers.IO) {
        val mod = loaded[id]?.module ?: return@withContext ModuleHealth.Rejected("Not installed")
        val h = mod.verifyHealth()
        refreshAll()
        h
    }

    fun remove(id: String) {
        val record = synchronized(this) { loaded.remove(id) }
        record?.module?.close()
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
            remove("enabled_$id")
            remove("added_$id")
        }
        setPlaybackOrder(_playbackOrder.value.filter { it != id })
        setDownloadOrder(_downloadOrder.value.filter { it != id })
        refreshAll()
    }

    fun refreshAll() {
        val snapshot = synchronized(this) { loaded.values.toList() }
        val list = snapshot.map { record ->
            val mod = record.module
            val id = mod.info.id
            val enabled = prefs.getBoolean("enabled_$id", true)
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
        registerStrippedExtensions(d.id, d.strippedUi, d.strippedAudioFx)
        module.onFieldsChanged(readFields(d.id, module))

        val saved = readSavedList(KEY_HTTP_LIST).filter { it.optString("id") != d.id }
        val item = JSONObject()
            .put("id", d.id)
            .put("baseUrl", d.baseUrl)
            .put("manifest", d.manifestJson)
            .put("uiStripped", d.strippedUi != null)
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
                uiStripped = d.strippedUi != null,
                audioFxStripped = d.strippedAudioFx != null,
                addedAtMs = prefs.getLong("added_${d.id}", now),
            )
        }
        refreshAll()
        return d.id
    }

    private fun installQuickJs(d: FormatDetector.DetectionResult.ReadyQuickJsIndex): String {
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
        val parsed = HttpAddonManifest.parse(d.manifestJson)
        val policy = CapabilityPolicy.inspectManifest(
            root = parsed?.second,
            declaredCapabilities = installed.opened.rawCapabilities,
            hasSurfaceBridge = installed.hasSurfaceBridge,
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
        registerStrippedExtensions(modId, policy.strippedUi, policy.strippedAudioFx)

        val vault = ModuleVault.open(context, modId)
        val adapter = MochyBridgeAdapter(context, installed.bridge, installed.opened, activeCaps, baseHttpClient, vault)
        adapter.onFieldsChanged(readFields(modId, adapter))

        val saved = readSavedList(KEY_CODE_LIST).filter { it.optString("id") != modId }
        val entry = JSONObject()
            .put("id", modId)
            .put("folder", installed.folder)
            .put("manifest", d.manifestJson)
            .put("certSha256", installed.certSha256)
            .put("fileName", d.zipUri.lastPathSegment ?: "module.mochyymodule.zip")
            .put("uiStripped", policy.strippedUi != null)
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
                uiStripped = policy.strippedUi != null,
                audioFxStripped = policy.strippedAudioFx != null,
                certSha256 = installed.certSha256,
                addedAtMs = prefs.getLong("added_$modId", now),
            )
        }
        refreshAll()
        return modId
    }

    private fun loadAll() {
        val next = linkedMapOf<String, LoadedRecord>()

        readSavedList(KEY_HTTP_LIST).forEach { obj ->
            runCatching {
                val baseUrl = obj.optString("baseUrl")
                val manifestJson = obj.optString("manifest")
                val det = FormatDetector.classifyHttpManifest(baseUrl, manifestJson)
                if (det is FormatDetector.DetectionResult.ReadyHttp) {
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
                    registerStrippedExtensions(det.id, det.strippedUi, det.strippedAudioFx)
                    mod.onFieldsChanged(readFields(det.id, mod))
                    next[det.id] = LoadedRecord(
                        module = mod,
                        origin = ModuleOrigin.WebUrl(baseUrl),
                        uiStripped = obj.optBoolean("uiStripped", det.strippedUi != null),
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
                if (id.isNotBlank() && indexUrl.isNotBlank()) {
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
                val loadedDex = MochyDexLoader.load(context, folder, pin) ?: return@forEach
                val parsed = HttpAddonManifest.parse(obj.optString("manifest"))
                val policy = CapabilityPolicy.inspectManifest(
                    root = parsed?.second,
                    declaredCapabilities = loadedDex.opened.rawCapabilities,
                    hasSurfaceBridge = loadedDex.hasSurfaceBridge,
                )
                if (policy !is CapabilityPolicy.PolicyDecision.Allowed) {
                    loadedDex.bridge.close()
                    return@forEach
                }
                val id = loadedDex.opened.info.id
                registerStrippedExtensions(id, policy.strippedUi, policy.strippedAudioFx)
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
                    uiStripped = policy.strippedUi != null,
                    audioFxStripped = policy.strippedAudioFx != null,
                    certSha256 = loadedDex.certSha256,
                    addedAtMs = prefs.getLong("added_$id", 0L),
                )
            }.onFailure { Timber.tag(TAG).w(it, "Failed to restore Mochy code module") }
        }

        synchronized(this) { loaded = next }
    }

    private fun registerStrippedExtensions(id: String, ui: DeclaredUiExtension?, fx: DeclaredAudioFx?) {
        if (ui != null && uiExtensionSlot.isEnabled) uiExtensionSlot.register(id, ui)
        if (fx != null && audioFxSlot.isEnabled) audioFxSlot.register(id, fx)
    }

    private fun readPicks(id: String, mod: ExternalModule): Map<String, String> =
        mod.choices.mapNotNull { choice ->
            prefs.getString("pick_${id}_${choice.id}", null)?.let { choice.id to it }
        }.toMap()

    private fun readFields(id: String, mod: ExternalModule?): Map<String, String> {
        mod ?: return emptyMap()
        return mod.fields.associate { field ->
            field.id to (prefs.getString("field_${id}_${field.id}", null) ?: field.default)
        }
    }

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
            .filter { ModuleCapability.AUDIO_SOURCE in it.module.capabilities }
            .map { it.id }
        val currentPlay = _playbackOrder.value
        val missingPlay = audioIds.filter { it !in currentPlay }
        if (missingPlay.isNotEmpty()) {
            val ytIdx = currentPlay.indexOf(YOUTUBE_ID).let { if (it < 0) currentPlay.size else it }
            setPlaybackOrder(currentPlay.take(ytIdx) + missingPlay + currentPlay.drop(ytIdx))
        }
        val currentDl = _downloadOrder.value
        val missingDl = audioIds.filter { it !in currentDl }
        if (missingDl.isNotEmpty()) {
            val ytIdx = currentDl.indexOf(YOUTUBE_ID).let { if (it < 0) currentDl.size else it }
            setDownloadOrder(currentDl.take(ytIdx) + missingDl + currentDl.drop(ytIdx))
        }
    }

    companion object {
        private const val TAG = "VibraModuleRegistry"
        const val YOUTUBE_ID = "youtube"
        private const val KEY_HTTP_LIST = "http_modules"
        private const val KEY_QJS_LIST = "qjs_modules"
        private const val KEY_CODE_LIST = "code_modules"
        private const val KEY_PLAYBACK_ORDER = "playback_order"
        private const val KEY_DOWNLOAD_ORDER = "download_order"
        private const val KEY_YOUTUBE_ENABLED = "youtube_enabled"
        private const val KEY_SEPARATE_DL_ORDER = "separate_download_order"
    }
}
