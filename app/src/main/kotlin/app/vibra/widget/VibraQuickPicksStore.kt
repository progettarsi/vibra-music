/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persists the Quick Picks speed-dial widget snapshot inside the isolated `vibra_widget`
 * DataStore so widgets render immediately offline or after process restarts without touching
 * the shared `settings` DataStore.
 */
object VibraQuickPicksStore {
    private const val MAX_JSON_BYTES = 65_536
    private val KEY_QUICK_PICKS_SNAPSHOT_JSON = stringPreferencesKey("quick_picks_snapshot_v1")

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    suspend fun getSnapshot(context: Context): QuickPicksWidgetSnapshot =
        runCatching {
            val raw = context.applicationContext.vibraWidgetDataStore.data.first()[KEY_QUICK_PICKS_SNAPSHOT_JSON]
            decodeSnapshot(raw)
        }.getOrDefault(QuickPicksWidgetSnapshot.Empty)

    suspend fun saveSnapshot(
        context: Context,
        snapshot: QuickPicksWidgetSnapshot,
    ) {
        val encoded = encodeSnapshot(snapshot) ?: return
        context.applicationContext.vibraWidgetDataStore.edit { prefs ->
            prefs[KEY_QUICK_PICKS_SNAPSHOT_JSON] = encoded
        }
    }

    internal fun encodeSnapshot(snapshot: QuickPicksWidgetSnapshot): String? =
        runCatching {
            val bounded =
                snapshot.copy(
                    items = snapshot.items.take(VibraQuickPicksSelector.DEFAULT_POOL_LIMIT),
                )
            val encoded = json.encodeToString(bounded)
            if (encoded.toByteArray(Charsets.UTF_8).size <= MAX_JSON_BYTES) encoded else null
        }.getOrNull()

    internal fun decodeSnapshot(raw: String?): QuickPicksWidgetSnapshot {
        if (raw.isNullOrBlank()) return QuickPicksWidgetSnapshot.Empty
        return runCatching {
            json.decodeFromString<QuickPicksWidgetSnapshot>(raw)
        }.getOrDefault(QuickPicksWidgetSnapshot.Empty)
    }
}
