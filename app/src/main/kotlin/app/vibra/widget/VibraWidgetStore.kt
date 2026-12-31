/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Isolated Preferences DataStore dedicated to VIBRA home screen widgets.
 * Kept strictly separate from the shared `settings` DataStore so playback/widget updates never
 * wake unrelated UI collectors (PERFORMANCE_ANDROID.md §6).
 */
internal val Context.vibraWidgetDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vibra_widget",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Serializable
internal data class PersistedWidgetQueue(
    val upcoming: List<QueueEntry> = emptyList(),
    val restart: QueueEntry? = null,
    val progress: Int = 0,
    val total: Int = 0,
) {
    fun toWidgetQueue(): WidgetQueue =
        WidgetQueue(
            upcoming = upcoming.take(QueueWidget.LIMIT),
            restart = restart,
            progress = progress.coerceIn(0, 1000),
            total = total.coerceAtLeast(0),
        )

    companion object {
        fun fromWidgetQueue(queue: WidgetQueue): PersistedWidgetQueue =
            PersistedWidgetQueue(
                upcoming = queue.upcoming.take(QueueWidget.LIMIT),
                restart = queue.restart,
                progress = queue.progress.coerceIn(0, 1000),
                total = queue.total.coerceAtLeast(0),
            )
    }
}

object VibraWidgetStore {
    private const val MAX_QUEUE_JSON_BYTES = 32_768

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    private val KEY_SURFACE_MODE = stringPreferencesKey("surface_mode")
    private val KEY_BLUR_OPACITY = intPreferencesKey("blur_opacity_percent")

    private val KEY_TRACK_KEY = stringPreferencesKey("track_key")
    private val KEY_TITLE = stringPreferencesKey("track_title")
    private val KEY_ARTIST = stringPreferencesKey("track_artist")
    private val KEY_ARTIST_IDS = stringPreferencesKey("track_artist_ids")
    private val KEY_IS_PLAYING = booleanPreferencesKey("is_playing")
    private val KEY_HAS_TRACK = booleanPreferencesKey("has_track")
    private val KEY_ART_PATH = stringPreferencesKey("art_path")
    private val KEY_ACCENT = intPreferencesKey("palette_accent")
    private val KEY_ON_ACCENT = intPreferencesKey("palette_on_accent")
    private val KEY_DYNAMIC_BG = intPreferencesKey("palette_dynamic_bg")
    private val KEY_DYNAMIC_BORDER = intPreferencesKey("palette_dynamic_border")
    private val KEY_QUEUE_JSON = stringPreferencesKey("widget_queue_v1")

    fun observeConfig(context: Context): Flow<VibraWidgetConfig> =
        context.applicationContext.vibraWidgetDataStore.data
            .catch { emit(emptyPreferences()) }
            .map(::readConfig)
            .distinctUntilChanged()

    suspend fun getConfig(context: Context): VibraWidgetConfig =
        runCatching {
            readConfig(context.applicationContext.vibraWidgetDataStore.data.first())
        }.getOrDefault(VibraWidgetConfig())

    suspend fun saveConfig(
        context: Context,
        config: VibraWidgetConfig,
    ) {
        context.applicationContext.vibraWidgetDataStore.edit { prefs ->
            prefs[KEY_SURFACE_MODE] = config.surfaceMode.name
            prefs[KEY_BLUR_OPACITY] = config.clampedOpacityPercent
        }
    }

    suspend fun getSnapshot(context: Context): VibraWidgetSnapshot =
        runCatching {
            readSnapshot(context.applicationContext.vibraWidgetDataStore.data.first())
        }.getOrDefault(VibraWidgetSnapshot.Idle)

    suspend fun saveSnapshot(
        context: Context,
        snapshot: VibraWidgetSnapshot,
    ) {
        context.applicationContext.vibraWidgetDataStore.edit { prefs ->
            writeSnapshot(prefs, snapshot)
        }
    }

    internal suspend fun getQueue(context: Context): WidgetQueue =
        runCatching {
            decodeQueue(context.applicationContext.vibraWidgetDataStore.data.first()[KEY_QUEUE_JSON])
        }.getOrDefault(WidgetQueue())

    internal suspend fun savePlaybackState(
        context: Context,
        snapshot: VibraWidgetSnapshot,
        queue: WidgetQueue?,
    ) {
        val encodedQueue = queue?.let(::encodeQueue)
        context.applicationContext.vibraWidgetDataStore.edit { prefs ->
            writeSnapshot(prefs, snapshot)
            if (queue != null) {
                if (encodedQueue != null) prefs[KEY_QUEUE_JSON] = encodedQueue else prefs.remove(KEY_QUEUE_JSON)
            }
        }
    }

    suspend fun clearPlaybackState(context: Context) {
        context.applicationContext.vibraWidgetDataStore.edit { prefs ->
            writeSnapshot(prefs, VibraWidgetSnapshot.Idle)
            prefs.remove(KEY_QUEUE_JSON)
        }
    }

    internal fun encodeQueue(queue: WidgetQueue): String? {
        if (queue.upcoming.isEmpty() && queue.restart == null && queue.progress == 0 && queue.total == 0) {
            return null
        }
        return runCatching {
            val encoded = json.encodeToString(PersistedWidgetQueue.fromWidgetQueue(queue))
            if (encoded.toByteArray(Charsets.UTF_8).size <= MAX_QUEUE_JSON_BYTES) encoded else null
        }.getOrNull()
    }

    internal fun decodeQueue(raw: String?): WidgetQueue {
        if (raw.isNullOrBlank()) return WidgetQueue()
        return runCatching {
            json.decodeFromString<PersistedWidgetQueue>(raw).toWidgetQueue()
        }.getOrDefault(WidgetQueue())
    }

    private fun writeSnapshot(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        snapshot: VibraWidgetSnapshot,
    ) {
        val key = snapshot.trackKey
        if (key != null) prefs[KEY_TRACK_KEY] = key else prefs.remove(KEY_TRACK_KEY)
        prefs[KEY_TITLE] = snapshot.title
        prefs[KEY_ARTIST] = snapshot.artist
        if (snapshot.artistIds.isNotEmpty()) {
            prefs[KEY_ARTIST_IDS] = json.encodeToString(snapshot.artistIds.distinct())
        } else {
            prefs.remove(KEY_ARTIST_IDS)
        }
        prefs[KEY_IS_PLAYING] = snapshot.isPlaying
        prefs[KEY_HAS_TRACK] = snapshot.hasTrack
        val artPath = snapshot.artPath
        if (artPath != null) prefs[KEY_ART_PATH] = artPath else prefs.remove(KEY_ART_PATH)
        prefs[KEY_ACCENT] = snapshot.palette.accentColor
        prefs[KEY_ON_ACCENT] = snapshot.palette.onAccentColor
        prefs[KEY_DYNAMIC_BG] = snapshot.palette.dynamicBgColor
        prefs[KEY_DYNAMIC_BORDER] = snapshot.palette.dynamicBorderColor
    }

    private fun readConfig(prefs: Preferences): VibraWidgetConfig =
        VibraWidgetConfig(
            surfaceMode = VibraWidgetSurfaceMode.fromStored(prefs[KEY_SURFACE_MODE]),
            blurOpacityPercent =
                (prefs[KEY_BLUR_OPACITY] ?: VibraWidgetConfig.DEFAULT_BLUR_OPACITY_PERCENT)
                    .coerceIn(
                        VibraWidgetConfig.MIN_BLUR_OPACITY_PERCENT,
                        VibraWidgetConfig.MAX_BLUR_OPACITY_PERCENT,
                    ),
        )

    private fun readSnapshot(prefs: Preferences): VibraWidgetSnapshot =
        VibraWidgetSnapshot(
            trackKey = prefs[KEY_TRACK_KEY],
            title = prefs[KEY_TITLE].orEmpty(),
            artist = prefs[KEY_ARTIST].orEmpty(),
            artistIds =
                prefs[KEY_ARTIST_IDS]
                    ?.let { raw -> runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull() }
                    .orEmpty(),
            isPlaying = prefs[KEY_IS_PLAYING] ?: false,
            hasTrack = prefs[KEY_HAS_TRACK] ?: false,
            artPath = prefs[KEY_ART_PATH],
            palette =
                VibraWidgetPalette(
                    accentColor = prefs[KEY_ACCENT] ?: VibraWidgetPalette.DEFAULT_ACCENT_COLOR,
                    onAccentColor = prefs[KEY_ON_ACCENT] ?: VibraWidgetPalette.DEFAULT_ON_ACCENT_COLOR,
                    dynamicBgColor = prefs[KEY_DYNAMIC_BG] ?: VibraWidgetPalette.NOIR_SOLID_BG_COLOR,
                    dynamicBorderColor = prefs[KEY_DYNAMIC_BORDER] ?: VibraWidgetPalette.NOIR_SOLID_BORDER_COLOR,
                ),
        )
}
