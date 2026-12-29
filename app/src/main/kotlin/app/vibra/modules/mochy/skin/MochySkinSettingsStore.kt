/*
 * Vibra (2026) — Dedicated single-source-of-truth store for per-module Mochy player skin settings.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy.skin

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import timber.log.Timber

/**
 * Single source of truth for per-module Mochy skin settings (`bottomSlot`, `dotsGrid`, `dotsMode`,
 * `btn1`, `btn2`, `progressStyle`, `coverMedia`, `tabText`, `lyricsBold`, `timeMode`, `vGap`, etc.).
 *
 * Shared by `VibraModuleRegistry` / `ModuleDetailScreen`, the in-player Customise sheet, and live
 * `toggle:` DSL buttons so all views stay strictly synchronized while remaining completely isolated
 * from the app-wide `settings` DataStore.
 */
class MochySkinSettingsStore private constructor(
    private val prefsProvider: (() -> SharedPreferences)?,
    private val ioScope: CoroutineScope,
) {
    constructor(context: Context) : this(
        prefsProvider = { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) },
        ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
    )

    companion object {
        private const val TAG = "MochySkinSettingsStore"
        private const val PREFS_NAME = "vibra_player_skin_settings"
        private const val KEY_ALL = "skin_settings_v1"

        fun inMemoryForTest(): MochySkinSettingsStore =
            MochySkinSettingsStore(
                prefsProvider = null,
                ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )
    }

    private val lock = Any()
    private val byModule = linkedMapOf<String, LinkedHashMap<String, String>>()
    private val clearedModules = hashSetOf<String>()
    private val mutatedKeys = hashMapOf<String, MutableSet<String>>()
    @Volatile
    private var hydrated = prefsProvider == null

    private val _allSettings = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    val allSettings: StateFlow<Map<String, Map<String, String>>> = _allSettings.asStateFlow()

    suspend fun ensureHydrated() {
        if (hydrated) return
        val provider = prefsProvider ?: return
        val raw =
            withContext(Dispatchers.IO) {
                runCatching { provider().getString(KEY_ALL, null) }.getOrNull()
            }
        var needsFlush = false
        synchronized(lock) {
            if (!hydrated) {
                if (!raw.isNullOrBlank()) {
                    parseAllJson(raw).forEach { (modId, map) ->
                        if (modId in clearedModules) {
                            needsFlush = true
                        } else {
                            val touched = mutatedKeys[modId]
                            if (touched.isNullOrEmpty()) {
                                byModule[modId] = LinkedHashMap(map)
                            } else {
                                val merged = LinkedHashMap<String, String>(map.size + touched.size)
                                for ((k, v) in map) {
                                    if (k !in touched) merged[k] = v
                                }
                                byModule[modId]?.forEach { (k, v) -> merged[k] = v }
                                byModule[modId] = merged
                                needsFlush = true
                            }
                        }
                    }
                }
                clearedModules.clear()
                mutatedKeys.clear()
                hydrated = true
                publishLocked()
            }
        }
        if (needsFlush) schedulePersist()
    }

    fun settingsFor(
        moduleId: String,
        defaults: List<MochySkinSetting> = emptyList(),
    ): Map<String, String> {
        val overrides = synchronized(lock) { byModule[moduleId]?.toMap().orEmpty() }
        if (defaults.isEmpty()) return overrides
        val merged = LinkedHashMap<String, String>(defaults.size + overrides.size)
        for (setting in defaults) {
            merged[setting.key] = overrides[setting.key] ?: setting.defaultValue
        }
        for ((k, v) in overrides) {
            if (k !in merged) merged[k] = v
        }
        return merged
    }

    fun setSetting(
        moduleId: String,
        key: String,
        value: String,
    ) {
        if (moduleId.isBlank() || key.isBlank()) return
        synchronized(lock) {
            if (!hydrated || prefsProvider == null) {
                mutatedKeys.getOrPut(moduleId) { hashSetOf() } += key
            }
            val modMap = byModule.getOrPut(moduleId) { linkedMapOf() }
            if (modMap[key] == value) return
            modMap[key] = value
            publishLocked()
        }
        schedulePersist()
    }

    fun toggleSetting(
        moduleId: String,
        key: String,
        defaultValue: Boolean = false,
    ): Boolean {
        var next = !defaultValue
        synchronized(lock) {
            if (!hydrated || prefsProvider == null) {
                mutatedKeys.getOrPut(moduleId) { hashSetOf() } += key
            }
            val modMap = byModule.getOrPut(moduleId) { linkedMapOf() }
            val current =
                when (modMap[key]?.trim()?.lowercase()) {
                    "true", "1", "yes", "on" -> true
                    "false", "0", "no", "off" -> false
                    else -> defaultValue
                }
            next = !current
            modMap[key] = next.toString()
            publishLocked()
        }
        schedulePersist()
        return next
    }

    fun resetModule(moduleId: String) {
        clearModule(moduleId)
    }

    fun clearModule(moduleId: String) {
        val shouldPersist =
            synchronized(lock) {
                clearedModules += moduleId
                mutatedKeys.remove(moduleId)
                val removed = byModule.remove(moduleId) != null
                if (removed) publishLocked()
                removed || !hydrated
            }
        if (shouldPersist) schedulePersist()
    }

    private fun publishLocked() {
        val snapshot = LinkedHashMap<String, Map<String, String>>(byModule.size)
        for ((modId, map) in byModule) {
            snapshot[modId] = map.toMap()
        }
        _allSettings.value = snapshot
    }

    private fun schedulePersist() {
        val provider = prefsProvider ?: return
        ioScope.launch {
            if (!hydrated) ensureHydrated()
            val encoded = synchronized(lock) { encodeAllLocked() }
            runCatching {
                provider().edit { putString(KEY_ALL, encoded) }
            }.onFailure { Timber.tag(TAG).w(it, "Failed to persist Mochy skin settings") }
        }
    }

    internal fun encodeForTest(): String = synchronized(lock) { encodeAllLocked() }

    internal fun hydrateFromJsonForTest(raw: String) {
        synchronized(lock) {
            parseAllJson(raw).forEach { (modId, map) ->
                if (modId !in clearedModules) {
                    val touched = mutatedKeys[modId]
                    if (touched.isNullOrEmpty()) {
                        byModule[modId] = LinkedHashMap(map)
                    } else {
                        val merged = LinkedHashMap<String, String>(map.size + touched.size)
                        for ((k, v) in map) {
                            if (k !in touched) merged[k] = v
                        }
                        byModule[modId]?.forEach { (k, v) -> merged[k] = v }
                        byModule[modId] = merged
                    }
                }
            }
            clearedModules.clear()
            mutatedKeys.clear()
            hydrated = true
            publishLocked()
        }
    }

    private fun encodeAllLocked(): String =
        buildJsonObject {
            for ((modId, map) in byModule) {
                put(
                    modId,
                    buildJsonObject {
                        for ((k, v) in map) {
                            put(k, v)
                        }
                    },
                )
            }
        }.toString()

    private fun parseAllJson(raw: String): Map<String, Map<String, String>> =
        runCatching {
            val root = Json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching emptyMap()
            val out = linkedMapOf<String, Map<String, String>>()
            for ((modId, elem) in root) {
                val obj = elem as? JsonObject ?: continue
                val map = linkedMapOf<String, String>()
                for ((k, v) in obj) {
                    (v as? JsonPrimitive)?.contentOrNull?.let { map[k] = it }
                }
                if (map.isNotEmpty()) out[modId] = map
            }
            out
        }.getOrDefault(emptyMap())
}
