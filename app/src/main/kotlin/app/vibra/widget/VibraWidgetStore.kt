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

/**
 * Isolated Preferences DataStore dedicated to VIBRA home screen widgets.
 * Kept strictly separate from the shared `settings` DataStore so playback/widget updates never
 * wake unrelated UI collectors (PERFORMANCE_ANDROID.md §6).
 */
internal val Context.vibraWidgetDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vibra_widget",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

object VibraWidgetStore {
    private val KEY_SURFACE_MODE = stringPreferencesKey("surface_mode")
    private val KEY_BLUR_OPACITY = intPreferencesKey("blur_opacity_percent")

    private val KEY_TRACK_KEY = stringPreferencesKey("track_key")
    private val KEY_TITLE = stringPreferencesKey("track_title")
    private val KEY_ARTIST = stringPreferencesKey("track_artist")
    private val KEY_IS_PLAYING = booleanPreferencesKey("is_playing")
    private val KEY_HAS_TRACK = booleanPreferencesKey("has_track")
    private val KEY_ART_PATH = stringPreferencesKey("art_path")
    private val KEY_ACCENT = intPreferencesKey("palette_accent")
    private val KEY_ON_ACCENT = intPreferencesKey("palette_on_accent")
    private val KEY_DYNAMIC_BG = intPreferencesKey("palette_dynamic_bg")
    private val KEY_DYNAMIC_BORDER = intPreferencesKey("palette_dynamic_border")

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
            val key = snapshot.trackKey
            if (key != null) prefs[KEY_TRACK_KEY] = key else prefs.remove(KEY_TRACK_KEY)
            prefs[KEY_TITLE] = snapshot.title
            prefs[KEY_ARTIST] = snapshot.artist
            prefs[KEY_IS_PLAYING] = snapshot.isPlaying
            prefs[KEY_HAS_TRACK] = snapshot.hasTrack
            val artPath = snapshot.artPath
            if (artPath != null) prefs[KEY_ART_PATH] = artPath else prefs.remove(KEY_ART_PATH)
            prefs[KEY_ACCENT] = snapshot.palette.accentColor
            prefs[KEY_ON_ACCENT] = snapshot.palette.onAccentColor
            prefs[KEY_DYNAMIC_BG] = snapshot.palette.dynamicBgColor
            prefs[KEY_DYNAMIC_BORDER] = snapshot.palette.dynamicBorderColor
        }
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
