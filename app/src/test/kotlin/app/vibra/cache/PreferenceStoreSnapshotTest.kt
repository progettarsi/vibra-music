/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.cache

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.utils.PreferenceStore
import moe.rukamori.archivetune.utils.get
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PreferenceStoreSnapshotTest {
    private class CountingPreferencesDataStore(
        private var current: Preferences,
    ) : DataStore<Preferences> {
        val dataCollectCount = AtomicInteger(0)

        override val data: Flow<Preferences> =
            flow {
                dataCollectCount.incrementAndGet()
                emit(current)
            }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            current = transform(current)
            return current
        }
    }

    @After
    fun tearDown() {
        PreferenceStore.bindForTests(store = null, preferences = null)
    }

    @Test
    fun observersShareInitialLoadAndFollowEditsWithoutOpeningTheStoreAgain() = runBlocking {
        val key = stringPreferencesKey("name")
        val store = CountingPreferencesDataStore(emptyPreferences())
        val other = CountingPreferencesDataStore(preferencesOf(key to "other"))
        PreferenceStore.bindForTests(store, null)
        val snapshots = PreferenceStore.snapshots(store)
        val waiting = List(100) {
            async(start = CoroutineStart.UNDISPATCHED) { snapshots.first()[key] }
        }
        assertEquals(0, waiting.count { it.isCompleted })
        PreferenceStore.bindForTests(store, preferencesOf(key to "initial"))
        waiting.forEach { assertEquals("initial", it.await()) }
        PreferenceStore.bindForTests(store, preferencesOf(key to "updated"))
        assertEquals("updated", snapshots.first()[key])
        PreferenceStore.bindForTests(store, emptyPreferences())
        assertNull(snapshots.first()[key])
        assertEquals(0, store.dataCollectCount.get())
        assertEquals("other", PreferenceStore.snapshots(other).first()[key])
        assertEquals(1, other.dataCollectCount.get())
    }

    @Test
    fun `default-key reads on bound DataStore hit in-memory snapshot without collecting data flow`() {
        val savedKey = stringPreferencesKey("saved_key")
        val unsetStringKey = stringPreferencesKey("unset_string_key")
        val unsetBoolKey = booleanPreferencesKey("unset_bool_key")
        val snapshot = preferencesOf(savedKey to "saved-value")
        val boundStore = CountingPreferencesDataStore(emptyPreferences())

        PreferenceStore.bindForTests(store = boundStore, preferences = snapshot)

        assertSame(snapshot, PreferenceStore.currentPreferencesFor(boundStore))
        assertEquals("saved-value", boundStore[savedKey])
        assertEquals("saved-value", boundStore.get(savedKey, "fallback"))
        assertNull(boundStore[unsetStringKey])
        assertEquals("default-str", boundStore.get(unsetStringKey, "default-str"))
        assertNull(boundStore[unsetBoolKey])
        assertEquals(true, boundStore.get(unsetBoolKey, true))
        assertEquals(0, boundStore.dataCollectCount.get())
    }

    @Test
    fun `different DataStore instances do not collide with bound PreferenceStore snapshot`() {
        val sharedKey = stringPreferencesKey("shared_key")
        val unsetKey = stringPreferencesKey("unset_key")
        val boundSnapshot = preferencesOf(sharedKey to "from-bound-settings")
        val boundStore = CountingPreferencesDataStore(boundSnapshot)
        val otherStore = CountingPreferencesDataStore(preferencesOf(sharedKey to "from-other-store"))

        PreferenceStore.bindForTests(store = boundStore, preferences = boundSnapshot)

        assertSame(boundSnapshot, PreferenceStore.currentPreferencesFor(boundStore))
        assertNull(PreferenceStore.currentPreferencesFor(otherStore))

        assertEquals("from-bound-settings", boundStore[sharedKey])
        assertEquals("from-bound-settings", boundStore.get(sharedKey, "default"))
        assertEquals(0, boundStore.dataCollectCount.get())

        assertEquals("from-other-store", otherStore[sharedKey])
        assertEquals("from-other-store", otherStore.get(sharedKey, "default"))
        assertEquals("other-default", otherStore.get(unsetKey, "other-default"))
        assertEquals(3, otherStore.dataCollectCount.get())
    }

    @Test
    fun `unloaded bound DataStore falls back to reading data flow off main thread`() {
        val key = stringPreferencesKey("cold_start_key")
        val boundStore = CountingPreferencesDataStore(preferencesOf(key to "from-disk"))

        PreferenceStore.bindForTests(store = boundStore, preferences = null)

        assertNull(PreferenceStore.currentPreferencesFor(boundStore))
        assertEquals("from-disk", boundStore.get(key, "default"))
        assertEquals(1, boundStore.dataCollectCount.get())
    }
}
