/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.library.LegacyPinnedPlaylistsDataMigration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.constants.HISTORY_DURATION_LEGACY_FLOAT_KEY
import moe.rukamori.archivetune.constants.HISTORY_DURATION_MAX
import moe.rukamori.archivetune.constants.HISTORY_DURATION_MIN
import moe.rukamori.archivetune.constants.HistoryDuration
import moe.rukamori.archivetune.constants.UpdateChannel
import moe.rukamori.archivetune.constants.UpdateChannelKey
import timber.log.Timber
import moe.rukamori.archivetune.extensions.toEnum
import kotlin.properties.ReadOnlyProperty

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler =
        ReplaceFileCorruptionHandler { ex ->
            VibraHealthLogger.error("DATASTORE", "Preferences DataStore corrupted; recovering with emptyPreferences", ex)
            emptyPreferences()
        },
    produceMigrations = { _ ->
        listOf(
            object : DataMigration<Preferences> {
                override suspend fun shouldMigrate(currentData: Preferences): Boolean =
                    currentData[HISTORY_DURATION_LEGACY_FLOAT_KEY] != null &&
                        currentData[HistoryDuration] == null

                override suspend fun migrate(currentData: Preferences): Preferences =
                    currentData.toMutablePreferences().apply {
                        val oldFloat = currentData[HISTORY_DURATION_LEGACY_FLOAT_KEY]
                        if (oldFloat != null) {
                            this[HistoryDuration] =
                                oldFloat
                                    .toInt()
                                    .coerceIn(HISTORY_DURATION_MIN, HISTORY_DURATION_MAX)
                            this.remove(HISTORY_DURATION_LEGACY_FLOAT_KEY)
                        }
                    }

                override suspend fun cleanUp() {}
            },
            object : DataMigration<Preferences> {
                override suspend fun shouldMigrate(currentData: Preferences): Boolean =
                    when (currentData[UpdateChannelKey]) {
                        "NIGHTLY", "DAILY_NIGHTLY", "CANARY" -> true
                        else -> false
                    }

                override suspend fun migrate(currentData: Preferences): Preferences =
                    currentData.toMutablePreferences().apply {
                        this[UpdateChannelKey] = UpdateChannel.ARTIFACT.name
                    }

                override suspend fun cleanUp() {}
            },
            // Vibra: one-time migration of legacy pinned playlists into the Profile Pinned Shelf before any read/edit.
            LegacyPinnedPlaylistsDataMigration,
        )
    },
)

object PreferenceStore {
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO + VibraHealthLogger.exceptionHandler("PreferenceStore"),
        )
    private val _prefs = MutableStateFlow<Preferences?>(null)
    private val ready = _prefs.filterNotNull()

    @Volatile private var started = false
    @Volatile private var boundDataStore: DataStore<Preferences>? = null
    @Volatile internal var fallbackWarningListener: ((String) -> Unit)? = null

    /**
     * Ensures the background DataStore collector is active so synchronous [DataStore.get]
     * call-sites hit the in-memory snapshot instead of blocking or falling back to defaults.
     * Safe to invoke from the main thread (non-blocking, idempotent).
     */
    fun warmUpAsync(context: Context) {
        start(context)
    }

    internal fun logFallbackWarning(message: String) {
        Timber.tag("DataStore").w(message)
        fallbackWarningListener?.invoke(message)
    }

    fun start(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
            val store = context.dataStore
            boundDataStore = store
            scope.launch {
                store.data
                    .retryWhen { cause, attempt ->
                        if (cause is CancellationException) {
                            false
                        } else {
                            VibraHealthLogger.warn(
                                "DATASTORE",
                                "PreferenceStore collector error (attempt ${attempt + 1}): ${cause.javaClass.simpleName}",
                                cause,
                            )
                            delay((attempt + 1).coerceAtMost(10L) * 500L)
                            true
                        }
                    }.catch { cause ->
                        if (cause is CancellationException) throw cause
                        VibraHealthLogger.error("DATASTORE", "PreferenceStore collector terminated", cause)
                    }.collect { preferences ->
                        _prefs.value = preferences
                    }
            }
        }
    }

    fun currentPreferencesFor(store: DataStore<Preferences>): Preferences? =
        if (boundDataStore === store) _prefs.value else null

    // Vibra: UI observers share the process collector, including its initial load and retries.
    @PublishedApi
    internal fun snapshots(store: DataStore<Preferences>) =
        if (boundDataStore === store) ready else store.data

    fun <T> get(key: Preferences.Key<T>): T? = _prefs.value?.get(key)

    fun launchEdit(
        dataStore: DataStore<Preferences>,
        block: MutablePreferences.() -> Unit,
    ) {
        scope.launch {
            dataStore.edit { prefs ->
                prefs.block()
            }
        }
    }

    internal fun bindForTests(
        store: DataStore<Preferences>?,
        preferences: Preferences?,
    ) {
        synchronized(this) {
            boundDataStore = store
            _prefs.value = preferences
        }
    }
}

private fun isMainThread(): Boolean =
    runCatching { Looper.getMainLooper()?.thread == Thread.currentThread() }.getOrDefault(false)

operator fun <T> DataStore<Preferences>.get(key: Preferences.Key<T>): T? {
    PreferenceStore.currentPreferencesFor(this)?.let { prefs ->
        return prefs[key]
    }
    return if (isMainThread()) {
        PreferenceStore.logFallbackWarning(
            "Cold PreferenceStore read on main thread for key=${key.name}; returning null",
        )
        null
    } else {
        val snapshot =
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(1500) {
                    data.first()
                }
            }
        if (snapshot == null) {
            PreferenceStore.logFallbackWarning(
                "DataStore.get timed out after 1500ms for key=${key.name}; returning null",
            )
            null
        } else {
            snapshot[key]
        }
    }
}

fun <T> DataStore<Preferences>.get(
    key: Preferences.Key<T>,
    defaultValue: T,
): T {
    PreferenceStore.currentPreferencesFor(this)?.let { prefs ->
        return prefs[key] ?: defaultValue
    }
    return if (isMainThread()) {
        PreferenceStore.logFallbackWarning(
            "Cold PreferenceStore read on main thread for key=${key.name}; returning default",
        )
        defaultValue
    } else {
        val snapshot =
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(1500) {
                    data.first()
                }
            }
        if (snapshot == null) {
            PreferenceStore.logFallbackWarning(
                "DataStore.get timed out after 1500ms for key=${key.name}; returning default",
            )
            defaultValue
        } else {
            snapshot[key] ?: defaultValue
        }
    }
}

suspend fun <T> DataStore<Preferences>.getAsync(key: Preferences.Key<T>): T? = data.first()[key]

suspend fun <T> DataStore<Preferences>.getAsync(
    key: Preferences.Key<T>,
    defaultValue: T,
): T = data.first()[key] ?: defaultValue

fun <T> preference(
    context: Context,
    key: Preferences.Key<T>,
    defaultValue: T,
) = ReadOnlyProperty<Any?, T> { _, _ -> context.dataStore[key] ?: defaultValue }

inline fun <reified T : Enum<T>> enumPreference(
    context: Context,
    key: Preferences.Key<String>,
    defaultValue: T,
) = ReadOnlyProperty<Any?, T> { _, _ -> context.dataStore[key].toEnum(defaultValue) }

@Composable
fun <T> rememberPreference(
    key: Preferences.Key<T>,
    defaultValue: T,
): MutableState<T> {
    val context = LocalContext.current

    val state =
        remember(context, key, defaultValue) {
            PreferenceStore.snapshots(context.dataStore)
                .map { it[key] ?: defaultValue }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(
            // Seed from the in-memory cache so a re-entered screen (e.g. back from Settings)
            // starts on the saved value instead of flashing the default for a frame.
            initialValue = remember(key, defaultValue) { PreferenceStore.get(key) ?: defaultValue },
        )

    return remember(context, key, state) {
        object : MutableState<T> {
            override var value: T
                get() = state.value
                set(value) {
                    PreferenceStore.launchEdit(context.dataStore) {
                        this[key] = value
                    }
                }

            override fun component1() = value

            override fun component2(): (T) -> Unit = { value = it }
        }
    }
}

@Composable
inline fun <reified T : Enum<T>> rememberEnumPreference(
    key: Preferences.Key<String>,
    defaultValue: T,
): MutableState<T> {
    val context = LocalContext.current

    val state =
        remember(context, key, defaultValue) {
            PreferenceStore.snapshots(context.dataStore)
                .map { it[key].toEnum(defaultValue = defaultValue) }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(
            initialValue = remember(key, defaultValue) { PreferenceStore.get(key).toEnum(defaultValue = defaultValue) },
        )

    return remember(context, key, state) {
        object : MutableState<T> {
            override var value: T
                get() = state.value
                set(value) {
                    PreferenceStore.launchEdit(context.dataStore) {
                        this[key] = value.name
                    }
                }

            override fun component1() = value

            override fun component2(): (T) -> Unit = { value = it }
        }
    }
}
