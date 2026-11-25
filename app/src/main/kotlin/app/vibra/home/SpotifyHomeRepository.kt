/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.home

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.constants.SpotifyActiveAccountIdKey
import moe.rukamori.archivetune.constants.SpotifySessionExpiredKey
import moe.rukamori.archivetune.constants.SpotifySpDcKey
import moe.rukamori.archivetune.network.NetworkMonitor
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyLibraryRepository
import moe.rukamori.archivetune.spotify.SpotifyRateLimitedException
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class SpotifyHomeSnapshot(
    val version: Int,
    val accountHash: String,
    val writtenAt: Long,
    val feed: SpotifyHomeFeed,
)

/** Bounded, atomic disk cache for the personalized Spotify home feed (mirrors [HomeSnapshotDisk]). */
internal class SpotifyHomeSnapshotDisk(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun read(accountHash: String): SpotifyHomeFeed? =
        mutex.withLock {
            try {
                if (!file.isFile) return@withLock null
                if (file.length() > MAX_BYTES) {
                    file.delete()
                    return@withLock null
                }
                val snapshot = json.decodeFromString<SpotifyHomeSnapshot>(file.readText())
                if (snapshot.version != SCHEMA_VERSION ||
                    snapshot.accountHash != accountHash ||
                    now() - snapshot.writtenAt !in 0..MAX_AGE_MS
                ) {
                    file.delete()
                    return@withLock null
                }
                snapshot.feed
            } catch (_: java.io.IOException) {
                null
            } catch (_: IllegalArgumentException) {
                file.delete()
                null
            }
        }

    suspend fun write(accountHash: String, feed: SpotifyHomeFeed) =
        mutex.withLock {
            if (feed.sections.isEmpty()) return@withLock
            val snapshot =
                SpotifyHomeSnapshot(
                    version = SCHEMA_VERSION,
                    accountHash = accountHash,
                    writtenAt = now(),
                    feed = feed,
                )
            val bytes = json.encodeToString(snapshot).toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_BYTES) return@withLock
            val temp = File(file.path + ".tmp")
            try {
                file.parentFile?.mkdirs()
                FileOutputStream(temp).use {
                    it.write(bytes)
                    it.fd.sync()
                }
                try {
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (_: java.io.IOException) {
                temp.delete()
            }
        }

    suspend fun clear() =
        mutex.withLock {
            file.delete()
            File(file.path + ".tmp").delete()
        }

    companion object {
        internal const val SCHEMA_VERSION = 1
        internal const val MAX_AGE_MS = 6L * 60 * 60 * 1_000L
        internal const val MAX_BYTES = 512 * 1024
    }
}

/**
 * Fetches and caches the personalized Spotify Home feed in parallel with YouTube Music.
 *
 * Guarantees:
 * - Zero overhead when Spotify is disconnected (no network calls, no disk reads).
 * - Never blocks Vibra Home startup or shows error banners if Spotify is offline, expired,
 *   rate-limited (HTTP 429), or has rotated its GQL persisted-query hash (HTTP 412).
 * - Shares the per-account HTTP 429 cooldown key with `SpotifySyncRepository`.
 */
@Singleton
class SpotifyHomeRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val spotifyLibrary: SpotifyLibraryRepository,
        private val network: NetworkMonitor,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val disk = SpotifyHomeSnapshotDisk(File(context.cacheDir, "vibra_spotify_home_v1.json"))
        private val fetchMutex = Mutex()

        private val _feed = MutableStateFlow<SpotifyHomeFeed?>(null)
        val feed: StateFlow<SpotifyHomeFeed?> = _feed.asStateFlow()

        @Volatile
        private var lastFetchedAt: Long = 0L

        @Volatile
        private var currentJob: Job? = null

        init {
            scope.launch {
                context.dataStore.data
                    .map { prefs ->
                        val spDc = prefs[SpotifySpDcKey].orEmpty()
                        val accountId = prefs[SpotifyActiveAccountIdKey].orEmpty()
                        spDc.isNotBlank() to (accountId.ifBlank { spDc })
                    }.distinctUntilChanged()
                    .collect { (connected, accountIdentity) ->
                        currentJob?.cancel()
                        lastFetchedAt = 0L
                        if (!connected) {
                            _feed.value = null
                            disk.clear()
                        } else {
                            val hash = accountHash(accountIdentity)
                            // Restore disk snapshot immediately so cold start blends on frame 1.
                            disk.read(hash)?.let { cached -> _feed.value = cached }
                            currentJob = scope.launch { refreshInternal(force = false) }
                        }
                    }
            }
        }

        /** Triggers a non-blocking refresh (e.g., on Home pull-to-refresh). */
        fun refresh(force: Boolean = true) {
            scope.launch {
                refreshInternal(force = force)
            }
        }

        private suspend fun refreshInternal(force: Boolean) {
            if (!fetchMutex.tryLock()) return
            try {
                val prefs = context.dataStore.data.first()
                val spDc = prefs[SpotifySpDcKey].orEmpty()
                if (spDc.isBlank()) {
                    _feed.value = null
                    return
                }

                val nowMs = System.currentTimeMillis()
                if (!force && _feed.value != null && nowMs - lastFetchedAt < MIN_AUTO_REFRESH_INTERVAL_MS) {
                    return
                }
                if (prefs[SpotifySessionExpiredKey] == true) return
                if (!network.isCurrentlyOnline()) return

                val accountId = prefs[SpotifyActiveAccountIdKey].orEmpty()
                if (accountId.isNotBlank()) {
                    val cooldownUntil = prefs[longPreferencesKey("spotify_cooldown_until_$accountId")] ?: 0L
                    if (cooldownUntil > nowMs) {
                        Timber.d("Spotify home skipped: cooldown active for %ds", (cooldownUntil - nowMs) / 1000L)
                        return
                    }
                }

                val fetched =
                    withContext(Dispatchers.IO) {
                        spotifyLibrary.homeFeed(sectionItemsLimit = SECTION_ITEMS_LIMIT)
                    }
                if (fetched.sections.isNotEmpty()) {
                    _feed.value = fetched
                    lastFetchedAt = System.currentTimeMillis()
                    val freshAccountId = context.dataStore.data.first()[SpotifyActiveAccountIdKey].orEmpty()
                    disk.write(accountHash(freshAccountId.ifBlank { spDc }), fetched)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpotifyRateLimitedException) {
                Timber.w("Spotify home rate-limited (%ds)", e.retryAfterSeconds)
                val accountId = context.dataStore.data.first()[SpotifyActiveAccountIdKey].orEmpty()
                if (accountId.isNotBlank()) {
                    val until = System.currentTimeMillis() + e.retryAfterSeconds * 1000L
                    context.dataStore.edit { editPrefs ->
                        editPrefs[longPreferencesKey("spotify_cooldown_until_$accountId")] = until
                    }
                }
            } catch (e: Spotify.SpotifyException) {
                Timber.w("Spotify home unavailable (HTTP %d): %s", e.statusCode, e.message)
            } catch (e: Throwable) {
                Timber.w("Spotify home fetch failed (%s)", e.javaClass.simpleName)
            } finally {
                fetchMutex.unlock()
            }
        }

        companion object {
            private const val SECTION_ITEMS_LIMIT = 12
            private const val MIN_AUTO_REFRESH_INTERVAL_MS = 10 * 60 * 1_000L

            internal fun accountHash(identity: String): String =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(identity.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                    .take(24)
        }
    }
