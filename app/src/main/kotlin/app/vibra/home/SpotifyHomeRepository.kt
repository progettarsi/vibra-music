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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.withTimeoutOrNull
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
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedSection
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifySavedAlbum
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
    val newReleases: List<SpotifyAlbum> = emptyList(),
)

/** Bounded, atomic disk cache for the personalized Spotify home feed (mirrors [HomeSnapshotDisk]). */
internal class SpotifyHomeSnapshotDisk(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun read(accountHash: String): Pair<SpotifyHomeFeed, List<SpotifyAlbum>>? =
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
                snapshot.feed to snapshot.newReleases
            } catch (_: java.io.IOException) {
                null
            } catch (_: IllegalArgumentException) {
                file.delete()
                null
            }
        }

    suspend fun write(
        accountHash: String,
        feed: SpotifyHomeFeed,
        newReleases: List<SpotifyAlbum> = emptyList(),
    ) =
        mutex.withLock {
            if (feed.sections.isEmpty() && newReleases.isEmpty()) return@withLock
            val snapshot =
                SpotifyHomeSnapshot(
                    version = SCHEMA_VERSION,
                    accountHash = accountHash,
                    writtenAt = now(),
                    feed = feed,
                    newReleases = newReleases,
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
        private val scope =
            CoroutineScope(
                SupervisorJob() + Dispatchers.IO + app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("SpotifyHomeRepository"),
            )
        private val disk = SpotifyHomeSnapshotDisk(File(context.cacheDir, "vibra_spotify_home_v1.json"))
        private val fetchMutex = Mutex()

        private val _feed = MutableStateFlow<SpotifyHomeFeed?>(null)
        val feed: StateFlow<SpotifyHomeFeed?> = _feed.asStateFlow()

        private val _newReleases = MutableStateFlow<List<SpotifyAlbum>>(emptyList())
        val newReleases: StateFlow<List<SpotifyAlbum>> = _newReleases.asStateFlow()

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
                            _newReleases.value = emptyList()
                            disk.clear()
                        } else {
                            val hash = accountHash(accountIdentity)
                            // Restore disk snapshot immediately so cold start blends on frame 1.
                            disk.read(hash)?.let { (cachedFeed, cachedReleases) ->
                                _feed.value = cachedFeed
                                _newReleases.value = cachedReleases
                            }
                            currentJob = scope.launch { refreshInternal(force = false) }
                        }
                    }
            }
        }

        /** Triggers a non-blocking refresh (e.g., on Home pull-to-refresh). */
        fun refresh(force: Boolean = true) {
            if (force) {
                currentJob?.cancel()
            }
            currentJob =
                scope.launch {
                    refreshInternal(force = force)
                }
        }

        /**
         * Runs a bounded refresh that callers (e.g. parallel Home refresh) can await without ever
         * blocking YouTube Home when Spotify is slow, disconnected, rate-limited, or unavailable.
         */
        suspend fun refreshAndAwait(
            force: Boolean = true,
            timeoutMs: Long = PARALLEL_HOME_WAIT_TIMEOUT_MS,
        ) {
            if (force) {
                currentJob?.cancel()
            }
            val job =
                scope.launch {
                    refreshInternal(force = force)
                }
            currentJob = job
            withTimeoutOrNull(timeoutMs) {
                job.join()
            }
        }

        private suspend fun refreshInternal(force: Boolean) {
            if (force) {
                fetchMutex.lock()
            } else if (!fetchMutex.tryLock()) {
                return
            }
            try {
                val prefs = context.dataStore.data.first()
                val spDc = prefs[SpotifySpDcKey].orEmpty()
                if (spDc.isBlank() && !Spotify.isAuthenticated()) {
                    _feed.value = null
                    _newReleases.value = emptyList()
                    return
                }

                val nowMs = System.currentTimeMillis()
                if (!force && _feed.value != null && nowMs - lastFetchedAt < MIN_AUTO_REFRESH_INTERVAL_MS) {
                    return
                }
                if (prefs[SpotifySessionExpiredKey] == true) {
                    if (!network.isCurrentlyOnline()) return
                    val recovered = spotifyLibrary.trySilentReconnectIfExpired()
                    if (!recovered) return
                }
                if (!network.isCurrentlyOnline()) return

                val accountId = prefs[SpotifyActiveAccountIdKey].orEmpty()
                if (accountId.isNotBlank()) {
                    val cooldownUntil = prefs[longPreferencesKey("spotify_cooldown_until_$accountId")] ?: 0L
                    if (cooldownUntil > nowMs) {
                        Timber.d("Spotify home skipped: cooldown active for %ds", (cooldownUntil - nowMs) / 1000L)
                        return
                    }
                }

                // Run Pathfinder GQL homeFeed + queryWhatsNewFeed IN PARALLEL with strict per-call timeouts,
                // so a rotated GQL home hash (HTTP 412) or slow home call NEVER cancels newReleases or blocks Home.
                var rateLimitedError: SpotifyRateLimitedException? = null
                val (primaryFeed, fetchedReleases) =
                    coroutineScope {
                        val feedDeferred =
                            async(Dispatchers.IO) {
                                withTimeoutOrNull(SPOTIFY_CALL_TIMEOUT_MS) {
                                    runCatching {
                                        spotifyLibrary.homeFeed(sectionItemsLimit = SECTION_ITEMS_LIMIT)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (err is SpotifyRateLimitedException) {
                                            rateLimitedError = err
                                        } else {
                                            Timber.w("Spotify GQL home() failed (%s): %s", err.javaClass.simpleName, err.message.orEmpty())
                                        }
                                    }.getOrNull()
                                }
                            }
                        val releasesDeferred =
                            async(Dispatchers.IO) {
                                withTimeoutOrNull(SPOTIFY_CALL_TIMEOUT_MS) {
                                    runCatching {
                                        spotifyLibrary.newReleases(limit = NEW_RELEASES_LIMIT)
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        if (err is SpotifyRateLimitedException) {
                                            rateLimitedError = err
                                        } else {
                                            Timber.d("Spotify new releases unavailable (%s)", err.javaClass.simpleName)
                                        }
                                    }.getOrNull()
                                }
                            }
                        feedDeferred.await() to releasesDeferred.await()
                    }

                rateLimitedError?.let { throw it }

                // Fallback when Pathfinder GQL `home` hash rotated (HTTP 412) or returned empty:
                // synthesize real personalized Spotify Home sections from verified authenticated endpoints
                // (libraryV3 playlists/albums/artists + spclient top artists) in parallel.
                val effectiveFeed =
                    if (primaryFeed != null && primaryFeed.sections.isNotEmpty()) {
                        primaryFeed
                    } else {
                        fetchAuthenticatedFallbackFeed(accountId = accountId)
                    }

                val resolvedReleases = fetchedReleases ?: _newReleases.value
                val hasNewFeed = effectiveFeed != null && effectiveFeed.sections.isNotEmpty()
                if (hasNewFeed || resolvedReleases.isNotEmpty()) {
                    if (hasNewFeed) _feed.value = effectiveFeed
                    _newReleases.value = resolvedReleases
                    lastFetchedAt = System.currentTimeMillis()
                    val freshAccountId = context.dataStore.data.first()[SpotifyActiveAccountIdKey].orEmpty()
                    val toPersist = _feed.value ?: effectiveFeed ?: SpotifyHomeFeed(greeting = null, sections = emptyList())
                    disk.write(
                        accountHash = accountHash(freshAccountId.ifBlank { spDc }),
                        feed = toPersist,
                        newReleases = resolvedReleases,
                    )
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

        /**
         * Builds personalized Spotify Home sections from verified authenticated endpoints
         * (`libraryV3` playlists/albums/artists + `spclient` top artists) when GQL `home` is
         * unavailable or its persisted-query hash rotated.
         */
        private suspend fun fetchAuthenticatedFallbackFeed(accountId: String): SpotifyHomeFeed? =
            withTimeoutOrNull(SPOTIFY_CALL_TIMEOUT_MS) {
                coroutineScope {
                    val playlistsDeferred =
                        async(Dispatchers.IO) {
                            runCatching {
                                spotifyLibrary.withAuthenticatedCall {
                                    spotifyLibrary.transport.myPlaylists(limit = 20, offset = 0).getOrThrow().items
                                }
                            }.onFailure { if (it is CancellationException) throw it }
                                .getOrDefault(emptyList())
                        }
                    val albumsDeferred =
                        async(Dispatchers.IO) {
                            runCatching {
                                spotifyLibrary.withAuthenticatedCall {
                                    spotifyLibrary.transport.myAlbums(limit = 12, offset = 0).getOrThrow().items
                                }
                            }.onFailure { if (it is CancellationException) throw it }
                                .getOrDefault(emptyList())
                        }
                    val artistsDeferred =
                        async(Dispatchers.IO) {
                            runCatching {
                                spotifyLibrary.withAuthenticatedCall {
                                    if (accountId.isNotBlank()) {
                                        Spotify.spclientProfileTopArtists(userId = accountId, limit = 12)
                                            .getOrNull()
                                            ?.takeIf { it.isNotEmpty() }
                                            ?: spotifyLibrary.transport.myArtists(limit = 12, offset = 0).getOrThrow().items
                                    } else {
                                        spotifyLibrary.transport.myArtists(limit = 12, offset = 0).getOrThrow().items
                                    }
                                }
                            }.onFailure { if (it is CancellationException) throw it }
                                .getOrDefault(emptyList())
                        }

                    buildFallbackSpotifyHomeFeed(
                        playlists = playlistsDeferred.await(),
                        savedAlbums = albumsDeferred.await(),
                        artists = artistsDeferred.await(),
                    )
                }
            }

        companion object {
            private const val SECTION_ITEMS_LIMIT = 12
            private const val NEW_RELEASES_LIMIT = 18
            private const val MIN_AUTO_REFRESH_INTERVAL_MS = 10 * 60 * 1_000L
            private const val SPOTIFY_CALL_TIMEOUT_MS = 6_000L
            private const val PARALLEL_HOME_WAIT_TIMEOUT_MS = 4_500L

            private val FALLBACK_MIX_KEYWORDS =
                listOf(
                    "daily mix",
                    "discover weekly",
                    "release radar",
                    "daylist",
                    "on repeat",
                    "repeat rewind",
                    "time capsule",
                    "mix del giorno",
                    "scoperte della settimana",
                    "radar delle novit",
                    "blend",
                    "made for",
                )

            internal fun buildFallbackSpotifyHomeFeed(
                playlists: List<SpotifyPlaylist>,
                savedAlbums: List<SpotifySavedAlbum>,
                artists: List<SpotifyArtist>,
            ): SpotifyHomeFeed? {
                val sections = mutableListOf<SpotifyHomeFeedSection>()

                val mappedPlaylists =
                    playlists
                        .filter { it.id.isNotBlank() && it.name.isNotBlank() }
                        .distinctBy { it.id }
                        .map { pl ->
                            val lower = pl.name.lowercase(java.util.Locale.ROOT)
                            val isSpotifyPersonal =
                                pl.owner?.displayName.equals("Spotify", ignoreCase = true) &&
                                    FALLBACK_MIX_KEYWORDS.any { it in lower }
                            SpotifyHomeFeedItem.Playlist(
                                uri = pl.uri ?: "spotify:playlist:${pl.id}",
                                id = pl.id,
                                name = pl.name,
                                description = pl.description,
                                format = null,
                                totalCount = pl.tracks?.total ?: 0,
                                imageUrl = pl.images.firstOrNull()?.url,
                                extractedColorHex = null,
                                ownerName = pl.owner?.displayName,
                                madeForUsername = if (isSpotifyPersonal) "spotify" else null,
                            )
                        }

                val (personalMixes, userPlaylists) = mappedPlaylists.partition { !it.madeForUsername.isNullOrBlank() }
                if (personalMixes.isNotEmpty()) {
                    sections +=
                        SpotifyHomeFeedSection(
                            sectionUri = "spotify:section:fallback_made_for_you",
                            title = "Made For You",
                            typename = "HomeGenericSectionData",
                            totalCount = personalMixes.size,
                            items = personalMixes.take(SECTION_ITEMS_LIMIT),
                        )
                }

                val mappedAlbums =
                    savedAlbums
                        .map { it.album }
                        .filter { it.id.isNotBlank() && it.name.isNotBlank() }
                        .distinctBy { it.id }
                        .take(SECTION_ITEMS_LIMIT)
                        .map { album ->
                            SpotifyHomeFeedItem.Album(
                                uri = album.uri ?: "spotify:album:${album.id}",
                                id = album.id,
                                name = album.name,
                                albumType = album.albumType,
                                artists = album.artists,
                                imageUrl = album.images.firstOrNull()?.url,
                            )
                        }
                if (mappedAlbums.isNotEmpty()) {
                    sections +=
                        SpotifyHomeFeedSection(
                            sectionUri = "spotify:section:fallback_albums",
                            title = "Jump back in",
                            typename = "HomeGenericSectionData",
                            totalCount = mappedAlbums.size,
                            items = mappedAlbums,
                        )
                }

                val mappedArtists =
                    artists
                        .filter { it.id.isNotBlank() && it.name.isNotBlank() }
                        .distinctBy { it.id }
                        .take(SECTION_ITEMS_LIMIT)
                        .map { artist ->
                            SpotifyHomeFeedItem.Artist(
                                uri = artist.uri ?: "spotify:artist:${artist.id}",
                                id = artist.id,
                                name = artist.name,
                                imageUrl = artist.images.firstOrNull()?.url,
                            )
                        }
                if (mappedArtists.isNotEmpty()) {
                    sections +=
                        SpotifyHomeFeedSection(
                            sectionUri = "spotify:section:fallback_artists",
                            title = "Your favourite artists",
                            typename = "HomeGenericSectionData",
                            totalCount = mappedArtists.size,
                            items = mappedArtists,
                        )
                }

                if (userPlaylists.size >= 2) {
                    sections +=
                        SpotifyHomeFeedSection(
                            sectionUri = "spotify:section:fallback_playlists",
                            title = "Your playlists",
                            typename = "HomeGenericSectionData",
                            totalCount = userPlaylists.size,
                            items = userPlaylists.take(SECTION_ITEMS_LIMIT),
                        )
                }

                return if (sections.isEmpty()) null else SpotifyHomeFeed(greeting = null, sections = sections)
            }

            internal fun accountHash(identity: String): String =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(identity.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                    .take(24)
        }
    }
