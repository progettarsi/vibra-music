/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.domain.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.utils.PreferenceStore
import moe.rukamori.archivetune.utils.dataStore

/**
 * Domain contract for reading and updating user preferences without coupling Vibra UI
 * composables directly to [Context.dataStore] or engine preference helpers.
 */
@Stable
interface SettingsRepository {
    fun <T> observe(
        key: Preferences.Key<T>,
        defaultValue: T,
    ): Flow<T>

    fun observeStringsByPrefix(prefix: String): Flow<Map<String, String>>

    fun <T> currentOrDefault(
        key: Preferences.Key<T>,
        defaultValue: T,
    ): T

    fun <T> set(
        key: Preferences.Key<T>,
        value: T,
    )
}

@Singleton
@Stable
class DataStoreSettingsRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : SettingsRepository {
        override fun <T> observe(
            key: Preferences.Key<T>,
            defaultValue: T,
        ): Flow<T> =
            PreferenceStore.snapshots(context.dataStore)
                .map { it[key] ?: defaultValue }
                .distinctUntilChanged()

        override fun observeStringsByPrefix(prefix: String): Flow<Map<String, String>> =
            PreferenceStore.snapshots(context.dataStore)
                .map { preferences ->
                    preferences.asMap().entries.mapNotNull { (key, value) ->
                        if (key.name.startsWith(prefix) && value is String) {
                            key.name.removePrefix(prefix) to value
                        } else {
                            null
                        }
                    }.toMap()
                }
                .distinctUntilChanged()

        override fun <T> currentOrDefault(
            key: Preferences.Key<T>,
            defaultValue: T,
        ): T = PreferenceStore.get(key) ?: defaultValue

        override fun <T> set(
            key: Preferences.Key<T>,
            value: T,
        ) {
            PreferenceStore.launchEdit(context.dataStore) {
                this[key] = value
            }
        }
    }

val LocalSettingsRepository = staticCompositionLocalOf<SettingsRepository?> { null }

@Composable
fun currentSettingsRepository(): SettingsRepository {
    LocalSettingsRepository.current?.let { return it }
    val appContext = LocalContext.current.applicationContext
    return remember(appContext) { DataStoreSettingsRepository(appContext) }
}

/** Lifecycle-aware read-only preference state backed by [LocalSettingsRepository]. */
@Composable
fun <T> rememberVibraSetting(
    key: Preferences.Key<T>,
    defaultValue: T,
    repository: SettingsRepository = currentSettingsRepository(),
): State<T> =
    remember(repository, key, defaultValue) {
        repository.observe(key, defaultValue)
    }.collectAsStateWithLifecycle(
        initialValue = remember(repository, key, defaultValue) { repository.currentOrDefault(key, defaultValue) },
    )

/** Lifecycle-aware read-write preference state backed by [LocalSettingsRepository]. */
@Composable
fun <T> rememberMutableVibraSetting(
    key: Preferences.Key<T>,
    defaultValue: T,
    repository: SettingsRepository = currentSettingsRepository(),
): MutableState<T> {
    val state = rememberVibraSetting(key, defaultValue, repository)
    return remember(repository, key, state) {
        object : MutableState<T> {
            override var value: T
                get() = state.value
                set(newValue) {
                    repository.set(key, newValue)
                }

            override fun component1(): T = value

            override fun component2(): (T) -> Unit = { value = it }
        }
    }
}
