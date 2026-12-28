/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.vibra.modules.mochy.skin.MochySkinBundleStore
import app.vibra.modules.mochy.skin.MochySkinDocument
import app.vibra.modules.mochy.skin.MochySkinDslParser
import app.vibra.modules.mochy.skin.MochySkinSettingsStore
import app.vibra.ui.player.MiniPlayerArtworkStyle
import app.vibra.ui.player.PlayerPlayButtonStyle
import app.vibra.ui.player.PlayerSeekBarStyle
import app.vibra.ui.player.PlayerStyleSpec
import app.vibra.ui.player.PlayerTransportButtonStyle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.constants.EnableMochyPlayerModsKey
import moe.rukamori.archivetune.utils.dataStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PlayerSkinsEntryPoint {
    fun playerSkinRegistry(): VibraPlayerSkinRegistry
}

/**
 * Thread-safe, zero-Main-Thread-I/O registry of declarative Mochy player skins.
 *
 * Hydrates its compact sanitized skin cache exclusively on [Dispatchers.IO] via [ensureHydrated]
 * so cold start in `VibraAppShell` never opens `SharedPreferences` or constructs `OkHttpClient` /
 * `QuickJsPool` on the Main Thread. Live mutations from [VibraModuleRegistry] always win over
 * delayed disk hydration via [mutatedModuleIds].
 */
@Singleton
class VibraPlayerSkinRegistry private constructor(
    private val appContext: Context?,
    private val prefsProvider: (() -> SharedPreferences)?,
    val settingsStore: MochySkinSettingsStore,
    private val ioScope: CoroutineScope,
    initialBetaEnabled: Boolean,
) : UiExtensionSlot {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        appContext = context.applicationContext,
        prefsProvider = { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) },
        settingsStore = MochySkinSettingsStore(context.applicationContext),
        ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
        initialBetaEnabled = false,
    )

    internal companion object {
        private const val TAG = "VibraPlayerSkinRegistry"
        private const val PREFS_NAME = "vibra_player_skins_cache"
        private const val KEY_CACHE = "skins_v1"
        private const val DSL_DOC_CACHE_LIMIT = 3

        /** Pure JVM constructor for unit tests without Android Context. */
        fun inMemoryForTest(betaEnabled: Boolean = true): VibraPlayerSkinRegistry =
            VibraPlayerSkinRegistry(
                appContext = null,
                prefsProvider = null,
                settingsStore = MochySkinSettingsStore.inMemoryForTest(),
                ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                initialBetaEnabled = betaEnabled,
            )

        internal fun encodeSpecsArray(
            specs: List<PlayerStyleSpec>,
            defaultModuleId: String,
        ): JsonArray =
            buildJsonArray {
                for (s in specs) {
                    add(
                        buildJsonObject {
                            put("id", s.id)
                            put("seekBarStyle", s.seekBarStyle.name)
                            put("playButtonStyle", s.playButtonStyle.name)
                            put("miniPlayerArtworkStyle", s.miniPlayerArtworkStyle.name)
                            put("morphPlayPauseIcon", s.morphPlayPauseIcon)
                            put("transportButtonStyle", s.transportButtonStyle.name)
                            put("displayName", s.displayName)
                            put("subtitle", s.subtitle)
                            put("sourceModuleId", s.sourceModuleId ?: defaultModuleId)
                            put("hasDslLayout", s.hasDslLayout)
                            s.fixedAccentColorArgb?.let { put("fixedAccentColorArgb", it) }
                        },
                    )
                }
            }

        internal fun encodeSpecsJson(
            specs: List<PlayerStyleSpec>,
            defaultModuleId: String,
        ): String = encodeSpecsArray(specs, defaultModuleId).toString()

        internal fun decodeSpecsJson(
            raw: String,
            defaultModuleId: String,
        ): List<PlayerStyleSpec> =
            runCatching {
                val arr = Json.parseToJsonElement(raw) as? JsonArray ?: return@runCatching emptyList()
                decodeSpecsArray(arr, defaultModuleId)
            }.getOrDefault(emptyList())

        private fun decodeSpecsArray(
            skinsArr: JsonArray,
            defaultModuleId: String,
        ): List<PlayerStyleSpec> {
            val list = mutableListOf<PlayerStyleSpec>()
            for (skinElem in skinsArr) {
                val s = skinElem as? JsonObject ?: continue
                val id = (s["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val seek =
                    PlayerSeekBarStyle.entries.firstOrNull {
                        it.name == (s["seekBarStyle"] as? JsonPrimitive)?.contentOrNull
                    } ?: PlayerSeekBarStyle.APPLE_LINE
                val play =
                    PlayerPlayButtonStyle.entries.firstOrNull {
                        it.name == (s["playButtonStyle"] as? JsonPrimitive)?.contentOrNull
                    } ?: PlayerPlayButtonStyle.CIRCLE_CONTRAST
                val mini =
                    MiniPlayerArtworkStyle.entries.firstOrNull {
                        it.name == (s["miniPlayerArtworkStyle"] as? JsonPrimitive)?.contentOrNull
                    } ?: MiniPlayerArtworkStyle.CIRCLE_STATIC
                val transport =
                    PlayerTransportButtonStyle.entries.firstOrNull {
                        it.name == (s["transportButtonStyle"] as? JsonPrimitive)?.contentOrNull
                    } ?: PlayerTransportButtonStyle.GLASS_CIRCLE
                val fixedAccent = (s["fixedAccentColorArgb"] as? JsonPrimitive)?.longOrNull
                val displayName = (s["displayName"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val subtitle = (s["subtitle"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val sourceMod = (s["sourceModuleId"] as? JsonPrimitive)?.contentOrNull?.ifBlank { defaultModuleId } ?: defaultModuleId
                val hasDslLayout = (s["hasDslLayout"] as? JsonPrimitive)?.booleanOrNull ?: false
                list +=
                    PlayerStyleSpec(
                        id = id,
                        seekBarStyle = seek,
                        playButtonStyle = play,
                        miniPlayerArtworkStyle = mini,
                        morphPlayPauseIcon = (s["morphPlayPauseIcon"] as? JsonPrimitive)?.booleanOrNull ?: true,
                        transportButtonStyle = transport,
                        fixedAccentColorArgb = fixedAccent,
                        displayName = displayName,
                        subtitle = subtitle,
                        sourceModuleId = sourceMod,
                        hasDslLayout = hasDslLayout,
                    )
            }
            return list
        }
    }

    private data class ModuleEntry(
        val skins: List<PlayerStyleSpec>,
        val enabled: Boolean,
    )

    override val isEnabled: Boolean = true

    private val lock = Any()
    private val byModule = linkedMapOf<String, ModuleEntry>()
    private val mutatedModuleIds = hashSetOf<String>()
    private val pendingEnabledOverrides = hashMapOf<String, Boolean>()
    private val dslDocCache = linkedMapOf<String, MochySkinDocument>()
    @Volatile
    private var hydrated = prefsProvider == null
    @Volatile
    private var betaEnabled = initialBetaEnabled
    @Volatile
    private var betaExplicitlySet = prefsProvider == null

    private val _skins = MutableStateFlow<List<PlayerStyleSpec>>(emptyList())
    val skins: StateFlow<List<PlayerStyleSpec>> = _skins.asStateFlow()

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /** Enables or disables declarative Mochy player skin exposure atomically (fail-closed default OFF). */
    fun setBetaEnabled(enabled: Boolean) {
        synchronized(lock) {
            betaExplicitlySet = true
            if (betaEnabled == enabled) return
            betaEnabled = enabled
            if (!enabled) {
                dslDocCache.clear()
            }
            publishLocked()
        }
    }

    /** Lazily hydrates cached declarative skins & skin settings on [Dispatchers.IO]. */
    suspend fun ensureHydrated() {
        settingsStore.ensureHydrated()
        val resolvedBeta =
            if (!betaExplicitlySet && appContext != null) {
                withContext(Dispatchers.IO) {
                    runCatching { appContext.dataStore.data.first()[EnableMochyPlayerModsKey] ?: false }
                        .getOrDefault(false)
                }
            } else {
                null
            }
        if (hydrated) {
            if (resolvedBeta != null) {
                synchronized(lock) {
                    if (!betaExplicitlySet) {
                        betaExplicitlySet = true
                        if (betaEnabled != resolvedBeta) {
                            betaEnabled = resolvedBeta
                            if (!resolvedBeta) dslDocCache.clear()
                            publishLocked()
                        }
                    }
                }
            }
            return
        }
        val provider = prefsProvider ?: return
        val raw =
            withContext(Dispatchers.IO) {
                runCatching { provider().getString(KEY_CACHE, null) }.getOrNull()
            }
        var needsFlush = false
        synchronized(lock) {
            if (resolvedBeta != null && !betaExplicitlySet) {
                betaExplicitlySet = true
                betaEnabled = resolvedBeta
                if (!resolvedBeta) dslDocCache.clear()
            }
            if (!hydrated) {
                if (!raw.isNullOrBlank()) {
                    parseCacheJson(raw).forEach { (modId, entry) ->
                        // Never overwrite live mutations applied before hydration completed.
                        if (modId !in mutatedModuleIds) {
                            val overrideEnabled = pendingEnabledOverrides.remove(modId)
                            byModule[modId] =
                                if (overrideEnabled != null) {
                                    needsFlush = true
                                    entry.copy(enabled = overrideEnabled)
                                } else {
                                    entry
                                }
                        } else {
                            needsFlush = true
                        }
                    }
                }
                pendingEnabledOverrides.clear()
                hydrated = true
                publishLocked()
            }
        }
        if (needsFlush) schedulePersist()
    }

    override fun register(
        moduleId: String,
        extension: DeclaredUiExtension,
        enabled: Boolean,
    ) {
        if (!extension.hasDeclarativePlayerSkin) {
            unregister(moduleId)
            return
        }
        synchronized(lock) {
            mutatedModuleIds += moduleId
            pendingEnabledOverrides.remove(moduleId)
            dslDocCache.remove(moduleId)
            byModule[moduleId] = ModuleEntry(skins = extension.playerSkins, enabled = enabled)
            publishLocked()
        }
        schedulePersist()
    }

    override fun unregister(moduleId: String) {
        val shouldPersist =
            synchronized(lock) {
                mutatedModuleIds += moduleId
                pendingEnabledOverrides.remove(moduleId)
                dslDocCache.remove(moduleId)
                val removed = byModule.remove(moduleId) != null
                if (removed) publishLocked()
                removed || !hydrated
            }
        if (shouldPersist) schedulePersist()
    }

    override fun setModuleEnabled(
        moduleId: String,
        enabled: Boolean,
    ) {
        val shouldPersist =
            synchronized(lock) {
                val existing = byModule[moduleId]
                if (existing != null) {
                    mutatedModuleIds += moduleId
                    pendingEnabledOverrides.remove(moduleId)
                    if (existing.enabled == enabled) return
                    byModule[moduleId] = existing.copy(enabled = enabled)
                    publishLocked()
                    true
                } else if (!hydrated) {
                    pendingEnabledOverrides[moduleId] = enabled
                    true
                } else {
                    false
                }
            }
        if (shouldPersist) schedulePersist()
    }

    override fun reconcileModules(activeModuleIds: Set<String>) {
        synchronized(lock) {
            val iterator = byModule.keys.iterator()
            while (iterator.hasNext()) {
                val id = iterator.next()
                if (id !in activeModuleIds) {
                    iterator.remove()
                    dslDocCache.remove(id)
                }
            }
            pendingEnabledOverrides.clear()
            hydrated = true
            publishLocked()
        }
        schedulePersist()
    }

    fun skinsForModule(moduleId: String): List<PlayerStyleSpec> =
        synchronized(lock) { byModule[moduleId]?.skins.orEmpty() }

    /** Non-blocking cache lookup for an already parsed [MochySkinDocument]. */
    fun peekDslDocument(moduleId: String): MochySkinDocument? {
        if (!betaEnabled) return null
        return synchronized(lock) { dslDocCache[moduleId] }
    }

    /**
     * Loads and parses a module's full [MochySkinDocument] from private bundle storage strictly on
     * [Dispatchers.IO] with a bounded 3-entry LRU cache. Returns `null` if unavailable or invalid.
     */
    suspend fun loadDslDocument(moduleId: String): MochySkinDocument? {
        if (!betaEnabled) return null
        synchronized(lock) {
            dslDocCache.remove(moduleId)?.let { cached ->
                dslDocCache[moduleId] = cached
                return cached
            }
        }
        val ctx = appContext ?: return null
        val loaded =
            withContext(Dispatchers.IO) {
                val manifestJson = MochySkinBundleStore.loadManifestJson(ctx, moduleId) ?: return@withContext null
                val bundleDir = MochySkinBundleStore.bundleDir(ctx, moduleId)
                MochySkinDslParser.parseJson(
                    moduleId = moduleId,
                    manifestJson = manifestJson,
                    bundleDirPath = bundleDir.path,
                )
            } ?: return null
        synchronized(lock) {
            dslDocCache.remove(moduleId)
            dslDocCache[moduleId] = loaded
            while (dslDocCache.size > DSL_DOC_CACHE_LIMIT) {
                val eldest = dslDocCache.keys.firstOrNull() ?: break
                dslDocCache.remove(eldest)
            }
        }
        return loaded
    }

    fun evictDslDocument(moduleId: String) {
        synchronized(lock) { dslDocCache.remove(moduleId) }
    }

    private fun publishLocked() {
        _skins.value =
            if (!betaEnabled) {
                emptyList()
            } else {
                byModule.values
                    .asSequence()
                    .filter { it.enabled }
                    .flatMap { it.skins.asSequence() }
                    .toList()
            }
        _revision.value = _revision.value + 1L
    }

    /**
     * Serialized latest-state writer: always executes sequentially on a 1-thread IO dispatcher,
     * hydrates any unread disk cache first if needed, and reads the freshest [encodeCacheLocked]
     * snapshot under [lock] so out-of-order writes can never clobber newer state.
     */
    private fun schedulePersist() {
        val provider = prefsProvider ?: return
        ioScope.launch {
            if (!hydrated) ensureHydrated()
            val json = synchronized(lock) { encodeCacheLocked() }
            runCatching {
                provider().edit { putString(KEY_CACHE, json) }
            }.onFailure { Timber.tag(TAG).w(it, "Failed to persist player skin cache") }
        }
    }

    internal fun encodeCacheForTest(): String = synchronized(lock) { encodeCacheLocked() }

    private fun encodeCacheLocked(): String =
        buildJsonArray {
            for ((modId, entry) in byModule) {
                add(
                    buildJsonObject {
                        put("moduleId", modId)
                        put("enabled", entry.enabled)
                        put("skins", encodeSpecsArray(entry.skins, modId))
                    },
                )
            }
        }.toString()

    internal fun hydrateFromCacheJsonForTest(raw: String) {
        synchronized(lock) {
            parseCacheJson(raw).forEach { (modId, entry) ->
                if (modId !in mutatedModuleIds) {
                    byModule[modId] = entry
                }
            }
            hydrated = true
            publishLocked()
        }
    }

    private fun parseCacheJson(raw: String): Map<String, ModuleEntry> =
        runCatching {
            val out = linkedMapOf<String, ModuleEntry>()
            val arr = Json.parseToJsonElement(raw) as? JsonArray ?: return@runCatching emptyMap()
            for (elem in arr) {
                val modObj = elem as? JsonObject ?: continue
                val modId = (modObj["moduleId"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val enabled = (modObj["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true
                val skinsArr = modObj["skins"] as? JsonArray ?: continue
                val list = decodeSpecsArray(skinsArr, modId)
                if (list.isNotEmpty()) {
                    out[modId] = ModuleEntry(skins = list, enabled = enabled)
                }
            }
            out
        }.getOrDefault(emptyMap())
}
