/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.spotify

import android.content.Context
import androidx.datastore.preferences.core.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.SpotifyAccessTokenExpiresAtKey
import moe.rukamori.archivetune.constants.SpotifyAccessTokenKey
import moe.rukamori.archivetune.constants.SpotifyAccountAvatarUrlKey
import moe.rukamori.archivetune.constants.SpotifyAccountNameKey
import moe.rukamori.archivetune.constants.SpotifyActiveAccountIdKey
import moe.rukamori.archivetune.constants.SpotifyLibraryPlaylistsCacheKey
import moe.rukamori.archivetune.constants.SpotifySessionExpiredKey
import moe.rukamori.archivetune.constants.SpotifySpDcKey
import moe.rukamori.archivetune.constants.SpotifySpKeyKey
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTracksRef
import moe.rukamori.archivetune.spotify.models.SpotifySavedAlbum
import moe.rukamori.archivetune.spotify.models.SpotifySavedTrack
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import moe.rukamori.archivetune.utils.clearWebAuthSession
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.reportException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpotifyLibraryRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val silentRefresher: SpotifySilentSessionRefresher,
    ) {
        private val _playlists = MutableStateFlow<List<SpotifyPlaylist>>(emptyList())
        val playlists: StateFlow<List<SpotifyPlaylist>> = _playlists.asStateFlow()

        private val _isRefreshing = MutableStateFlow(false)
        val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

        private val _errorMessage = MutableStateFlow<String?>(null)
        val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

        private val _sessionExpired = MutableStateFlow(false)
        val sessionExpired: StateFlow<Boolean> = _sessionExpired.asStateFlow()

        private val tokenRefreshMutex = Mutex()
        private var hashHookInstalled = false

        val transport: SpotifyTransport = SpotifyWebTransport

        private fun ensureHashHookInstalled() {
            if (hashHookInstalled) return
            hashHookInstalled = true
            // Vibra: persist & reload runtime hashes when Spotify rotates persisted-query hashes.
            Spotify.onHashExpired = { _ ->
                // Triggered synchronously from spotifycore; caller handles retry/fallback.
            }
        }

        suspend fun restoreCachedPlaylists() {
            withContext(Dispatchers.IO) {
                if (_playlists.value.isNotEmpty()) return@withContext
                val cached =
                    context.dataStore.data
                        .first()[SpotifyLibraryPlaylistsCacheKey]
                        .orEmpty()
                if (cached.isBlank()) return@withContext
                runCatching {
                    spotifyCacheJson.decodeFromString(
                        ListSerializer(SpotifyPlaylist.serializer()),
                        cached,
                    )
                }.onSuccess { playlists ->
                    _playlists.value = playlists
                }.onFailure { error ->
                    reportException(error)
                    context.dataStore.edit { prefs ->
                        prefs.remove(SpotifyLibraryPlaylistsCacheKey)
                    }
                }
            }
        }

        suspend fun restoreSession(): SpotifyAccountSession =
            withContext(Dispatchers.IO) {
                val prefs = context.dataStore.data.first()
                val token = prefs[SpotifyAccessTokenKey].orEmpty()
                val expiresAt = prefs[SpotifyAccessTokenExpiresAtKey] ?: 0L
                val accountName = prefs[SpotifyAccountNameKey].orEmpty()
                val avatarUrl = prefs[SpotifyAccountAvatarUrlKey]

                if (token.isNotBlank() && expiresAt > System.currentTimeMillis() + TOKEN_EXPIRY_GRACE_MS) {
                    Spotify.accessToken = token
                    return@withContext SpotifyAccountSession(
                        isAuthenticated = true,
                        accountName = accountName,
                        accountAvatarUrl = avatarUrl,
                    )
                }

                val spDc = prefs[SpotifySpDcKey].orEmpty()
                if (spDc.isBlank()) return@withContext SpotifyAccountSession()

                refreshAccessToken(spDc = spDc, spKey = prefs[SpotifySpKeyKey].orEmpty())
                    .fold(
                        onSuccess = {
                            val refreshed = context.dataStore.data.first()
                            SpotifyAccountSession(
                                isAuthenticated = true,
                                accountName = refreshed[SpotifyAccountNameKey].orEmpty(),
                                accountAvatarUrl = refreshed[SpotifyAccountAvatarUrlKey],
                            )
                        },
                        onFailure = {
                            if (it is CancellationException) throw it
                            reportException(it)
                            SpotifyAccountSession()
                        },
                    )
            }

        suspend fun connectWithCookies(
            spDc: String,
            spKey: String,
        ): SpotifyAccountSession =
            withContext(Dispatchers.IO) {
                var credentialsChanged = false
                context.dataStore.edit { prefs ->
                    credentialsChanged =
                        prefs[SpotifySpDcKey] != spDc || prefs[SpotifySpKeyKey].orEmpty() != spKey
                    prefs[SpotifySpDcKey] = spDc
                    prefs.remove(SpotifyLibraryPlaylistsCacheKey)
                    if (spKey.isNotBlank()) {
                        prefs[SpotifySpKeyKey] = spKey
                    } else {
                        prefs.remove(SpotifySpKeyKey)
                    }
                    if (credentialsChanged) {
                        prefs.remove(SpotifyAccessTokenKey)
                        prefs.remove(SpotifyAccessTokenExpiresAtKey)
                    }
                }
                if (credentialsChanged) Spotify.accessToken = null
                _playlists.value = emptyList()
                _errorMessage.value = null
                _sessionExpired.value = false
                context.dataStore.edit { prefs -> prefs[SpotifySessionExpiredKey] = false }
                refreshAccessToken(spDc = spDc, spKey = spKey).getOrThrow()
                val prefs = context.dataStore.data.first()
                SpotifyAccountSession(
                    isAuthenticated = true,
                    accountName = prefs[SpotifyAccountNameKey].orEmpty(),
                    accountAvatarUrl = prefs[SpotifyAccountAvatarUrlKey],
                )
            }

        suspend fun logout() {
            withContext(Dispatchers.IO) {
                context.dataStore.edit { prefs ->
                    prefs.remove(SpotifySpDcKey)
                    prefs.remove(SpotifySpKeyKey)
                    prefs.remove(SpotifyAccessTokenKey)
                    prefs.remove(SpotifyAccessTokenExpiresAtKey)
                    prefs.remove(SpotifyAccountNameKey)
                    prefs.remove(SpotifyAccountAvatarUrlKey)
                    prefs.remove(SpotifyActiveAccountIdKey)
                    prefs.remove(SpotifySessionExpiredKey)
                    prefs.remove(SpotifyLibraryPlaylistsCacheKey)
                }
                _playlists.value = emptyList()
                _errorMessage.value = null
                _sessionExpired.value = false
                Spotify.accessToken = null
                runCatching { clearWebAuthSession(context) }
                    .onFailure(::reportException)
            }
        }

        suspend fun refreshPlaylists(): List<SpotifyPlaylist> =
            withContext(Dispatchers.IO) {
                _isRefreshing.value = true
                _errorMessage.value = null
                try {
                    ensureAuthenticated()
                    refreshProfile()
                    val loaded = fetchAllPlaylists()
                    _playlists.value = loaded
                    context.dataStore.edit { prefs ->
                        prefs[SpotifyLibraryPlaylistsCacheKey] =
                            spotifyCacheJson.encodeToString(
                                ListSerializer(SpotifyPlaylist.serializer()),
                                loaded,
                            )
                    }
                    loaded
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    reportException(error)
                    _errorMessage.value = error.message
                    _playlists.value
                } finally {
                    _isRefreshing.value = false
                }
            }

        suspend fun playlist(playlistId: String): SpotifyPlaylist =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                spotifyCallWithTokenRetry {
                    Spotify.playlist(playlistId).getOrThrow()
                }
            }

        suspend fun playlistTracks(playlistId: String): List<SpotifyTrack> =
            playlistTrackItems(playlistId).mapNotNull { it.track?.takeUnless(SpotifyTrack::isLocal) }

        /** Vibra: full playlist items including `uid` & `addedAt`, using rawCount pagination. */
        suspend fun playlistTrackItems(playlistId: String): List<SpotifyPlaylistTrack> =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                val items = ArrayList<SpotifyPlaylistTrack>()
                forEachPlaylistTracksPage(playlistId) { page ->
                    items += page.items.filterNot { it.isLocal || it.track?.isLocal == true }
                    true
                }
                items
            }

        suspend fun forEachPlaylistTracksPage(
            playlistId: String,
            limit: Int = 50,
            onPage: suspend (SpotifyPaging<SpotifyPlaylistTrack>) -> Boolean,
        ) = withContext(Dispatchers.IO) {
            ensureAuthenticated()
            var offset = 0
            while (true) {
                val page =
                    spotifyCallWithTokenRetry {
                        transport.playlistTracks(playlistId = playlistId, limit = limit, offset = offset).getOrThrow()
                    }
                val step = page.rawCount.coerceAtLeast(page.items.size)
                if (step <= 0) break
                val keepGoing = onPage(page)
                offset += step
                if (!keepGoing || (page.total > 0 && offset >= page.total)) break
            }
        }

        suspend fun likedSongs(): List<SpotifyTrack> =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                val tracks = ArrayList<SpotifyTrack>()
                forEachLikedSongsPage { page ->
                    tracks += page.items.map { it.track }.filterNot(SpotifyTrack::isLocal)
                    true
                }
                tracks
            }

        /** Vibra: streams liked songs page-by-page using rawCount so filtered/local items never truncate pagination. */
        suspend fun forEachLikedSongsPage(
            limit: Int = 50,
            startOffset: Int = 0,
            onPage: suspend (SpotifyPaging<SpotifySavedTrack>) -> Boolean,
        ) = withContext(Dispatchers.IO) {
            ensureAuthenticated()
            var offset = startOffset
            while (true) {
                val page =
                    spotifyCallWithTokenRetry {
                        transport.likedSongs(limit = limit, offset = offset).getOrThrow()
                    }
                val step = page.rawCount.coerceAtLeast(page.items.size)
                if (step <= 0) break
                val keepGoing = onPage(page)
                offset += step
                if (!keepGoing || (page.total > 0 && offset >= page.total)) break
            }
        }

        /** Vibra: saved albums, paged via rawCount. */
        suspend fun savedAlbums(): List<SpotifySavedAlbum> =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                val albums = ArrayList<SpotifySavedAlbum>()
                forEachSavedAlbumsPage { page ->
                    albums += page.items
                    true
                }
                albums.distinctBy { it.album.id }
            }

        suspend fun forEachSavedAlbumsPage(
            limit: Int = 50,
            onPage: suspend (SpotifyPaging<SpotifySavedAlbum>) -> Boolean,
        ) = withContext(Dispatchers.IO) {
            ensureAuthenticated()
            var offset = 0
            while (true) {
                val page =
                    spotifyCallWithTokenRetry {
                        transport.myAlbums(limit = limit, offset = offset).getOrThrow()
                    }
                val step = page.rawCount.coerceAtLeast(page.items.size)
                if (step <= 0) break
                val keepGoing = onPage(page)
                offset += step
                if (!keepGoing || (page.total > 0 && offset >= page.total)) break
            }
        }

        /** Vibra: followed artists, paged via rawCount so skipped wrappers never truncate the list. */
        suspend fun followedArtists(): List<SpotifyArtist> =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                val artists = mutableListOf<SpotifyArtist>()
                var offset = 0
                while (true) {
                    val page = spotifyCallWithTokenRetry { transport.myArtists(limit = 50, offset = offset).getOrThrow() }
                    val step = page.rawCount.coerceAtLeast(page.items.size)
                    if (step <= 0) break
                    artists += page.items
                    offset += step
                    if (page.total > 0 && offset >= page.total) break
                }
                artists.distinctBy { it.id }
            }

        /** Vibra: personalized Spotify home feed (Daily Mix, Discover Weekly, Release Radar, etc.). */
        suspend fun homeFeed(sectionItemsLimit: Int = 12): moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                spotifyCallWithTokenRetry {
                    transport.home(sectionItemsLimit = sectionItemsLimit).getOrThrow()
                }
            }

        /** Vibra: recent releases from artists followed on Spotify (GQL queryWhatsNewFeed). */
        suspend fun newReleases(limit: Int = 20): List<SpotifyAlbum> =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                spotifyCallWithTokenRetry {
                    transport.newReleases(limit = limit, offset = 0).getOrThrow().items
                }
            }

        /** Vibra: Spotify algorithmic Song Radio / Autoplay tracks for a seed track URI. */
        suspend fun radioTracks(
            seedTrackUri: String,
            limit: Int = 25,
        ): List<SpotifyTrack> =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                spotifyCallWithTokenRetry {
                    transport.radioTracks(seedTrackUri = seedTrackUri, limit = limit).getOrThrow()
                }
            }

        suspend fun <T> withAuthenticatedCall(block: suspend () -> T): T =
            withContext(Dispatchers.IO) {
                ensureAuthenticated()
                spotifyCallWithTokenRetry(block)
            }

        private suspend fun ensureAuthenticated() {
            ensureHashHookInstalled()
            val prefs = context.dataStore.data.first()
            val token = prefs[SpotifyAccessTokenKey].orEmpty()
            val expiresAt = prefs[SpotifyAccessTokenExpiresAtKey] ?: 0L
            if (token.isNotBlank() && expiresAt > System.currentTimeMillis() + TOKEN_EXPIRY_GRACE_MS) {
                Spotify.accessToken = token
                return
            }

            val spDc = prefs[SpotifySpDcKey].orEmpty()
            if (spDc.isBlank()) {
                throw IllegalStateException(context.getString(R.string.spotify_not_connected))
            }
            refreshAccessToken(spDc = spDc, spKey = prefs[SpotifySpKeyKey].orEmpty()).getOrThrow()
        }

        private suspend fun refreshAccessToken(
            spDc: String,
            spKey: String,
            rejectedAccessToken: String? = null,
            allowSilentCookieRecovery: Boolean = true,
        ): Result<Unit> =
            try {
                var refreshedNewToken = false
                tokenRefreshMutex.withLock {
                    val prefs = context.dataStore.data.first()
                    val storedAccessToken = prefs[SpotifyAccessTokenKey].orEmpty()
                    val storedExpiresAt = prefs[SpotifyAccessTokenExpiresAtKey] ?: 0L
                    val credentialsMatch =
                        prefs[SpotifySpDcKey].orEmpty() == spDc &&
                            prefs[SpotifySpKeyKey].orEmpty() == spKey
                    val canReuseStoredToken =
                        credentialsMatch &&
                            storedAccessToken.isNotBlank() &&
                            storedExpiresAt > System.currentTimeMillis() + TOKEN_EXPIRY_GRACE_MS &&
                            (rejectedAccessToken == null || storedAccessToken != rejectedAccessToken)

                    if (canReuseStoredToken) {
                        Spotify.accessToken = storedAccessToken
                        return@withLock
                    }

                    var activeSpDc = spDc
                    var activeSpKey = spKey
                    val token =
                        runCatching {
                            SpotifyAuth.fetchAccessToken(spDc = activeSpDc, spKey = activeSpKey).getOrThrow()
                        }.getOrElse { firstErr ->
                            val is401 = (firstErr as? Spotify.SpotifyException)?.statusCode == 401
                            if (!is401 || !allowSilentCookieRecovery) throw firstErr
                            val recovered =
                                silentRefresher.tryRefresh(rejectedSpDc = activeSpDc)
                                    ?: throw firstErr
                            activeSpDc = recovered.spDc
                            activeSpKey = recovered.spKey
                            SpotifyAuth.fetchAccessToken(spDc = activeSpDc, spKey = activeSpKey).getOrThrow()
                        }

                    Spotify.accessToken = token.accessToken
                    context.dataStore.edit { mutablePrefs ->
                        if (activeSpDc != spDc || activeSpKey != spKey) {
                            mutablePrefs[SpotifySpDcKey] = activeSpDc
                            if (activeSpKey.isNotBlank()) {
                                mutablePrefs[SpotifySpKeyKey] = activeSpKey
                            } else {
                                mutablePrefs.remove(SpotifySpKeyKey)
                            }
                        }
                        mutablePrefs[SpotifyAccessTokenKey] = token.accessToken
                        mutablePrefs[SpotifyAccessTokenExpiresAtKey] = token.accessTokenExpirationTimestampMs
                        mutablePrefs[SpotifySessionExpiredKey] = false
                    }
                    _sessionExpired.value = false
                    refreshedNewToken = true
                }
                // Vibra: keep profile network call outside tokenRefreshMutex so parallel callers never block on it.
                if (refreshedNewToken) refreshProfile()
                Result.success(Unit)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if ((error as? Spotify.SpotifyException)?.statusCode == 401) {
                    markSessionExpired()
                }
                Result.failure(error)
            }

        private suspend fun markSessionExpired() {
            _sessionExpired.value = true
            context.dataStore.edit { prefs ->
                prefs[SpotifySessionExpiredKey] = true
            }
        }

        private suspend fun refreshProfile() {
            transport
                .me()
                .onSuccess { user ->
                    context.dataStore.edit { prefs ->
                        if (user.id.isNotBlank()) prefs[SpotifyActiveAccountIdKey] = user.id
                        prefs[SpotifyAccountNameKey] = user.displayName.orEmpty()
                        user.images
                            .firstOrNull()
                            ?.url
                            ?.let { prefs[SpotifyAccountAvatarUrlKey] = it }
                            ?: prefs.remove(SpotifyAccountAvatarUrlKey)
                    }
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                }
        }

        private suspend fun fetchAllPlaylists(): List<SpotifyPlaylist> {
            val playlists = ArrayList<SpotifyPlaylist>()
            var offset = 0
            val limit = 50

            while (true) {
                val page =
                    spotifyCallWithTokenRetry {
                        transport.myPlaylists(limit = limit, offset = offset).getOrThrow()
                    }
                val step = page.rawCount.coerceAtLeast(page.items.size)
                if (step <= 0) break
                playlists +=
                    page.items.map { playlist ->
                        if (playlist.tracks?.total != null) {
                            playlist
                        } else {
                            playlistTrackCount(playlist.id)
                                ?.let { playlist.copy(tracks = SpotifyPlaylistTracksRef(total = it)) }
                                ?: playlist
                        }
                    }
                offset += step
                if (page.total > 0 && offset >= page.total) break
            }

            return playlists.distinctBy { it.id }
        }

        private suspend fun playlistTrackCount(playlistId: String): Int? =
            try {
                spotifyCallWithTokenRetry {
                    transport
                        .playlistTracks(
                            playlistId = playlistId,
                            limit = 1,
                            offset = 0,
                        ).getOrThrow()
                }.total
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                reportException(error)
                null
            }

        /**
         * Attempts to silently recover an expired Spotify session via persistent WebView cookies.
         * Returns true if a fresh valid token was obtained and session expiry was cleared.
         */
        suspend fun trySilentReconnectIfExpired(): Boolean =
            withContext(Dispatchers.IO) {
                val prefs = context.dataStore.data.first()
                val spDc = prefs[SpotifySpDcKey].orEmpty()
                if (spDc.isBlank()) return@withContext false
                if (prefs[SpotifySessionExpiredKey] != true && !_sessionExpired.value) return@withContext true
                val recovered = silentRefresher.tryRefresh(rejectedSpDc = spDc) ?: return@withContext false
                val result =
                    refreshAccessToken(
                        spDc = recovered.spDc,
                        spKey = recovered.spKey,
                        allowSilentCookieRecovery = false,
                    )
                if (result.isSuccess) {
                    context.dataStore.edit { editPrefs ->
                        editPrefs[SpotifySpDcKey] = recovered.spDc
                        if (recovered.spKey.isNotBlank()) {
                            editPrefs[SpotifySpKeyKey] = recovered.spKey
                        } else {
                            editPrefs.remove(SpotifySpKeyKey)
                        }
                    }
                    true
                } else {
                    false
                }
            }

        private suspend fun <T> spotifyCallWithTokenRetry(block: suspend () -> T): T =
            Spotify.accessToken.let { rejectedAccessToken ->
                runCatching { block() }
                    .getOrElse { error ->
                        if ((error as? Spotify.SpotifyException)?.statusCode != 401) throw error
                        val prefs = context.dataStore.data.first()
                        val spDc = prefs[SpotifySpDcKey].orEmpty()
                        if (spDc.isBlank()) throw error
                        refreshAccessToken(
                            spDc = spDc,
                            spKey = prefs[SpotifySpKeyKey].orEmpty(),
                            rejectedAccessToken = rejectedAccessToken,
                        ).getOrThrow()
                        // Vibra: if the freshly minted token STILL gets 401, attempt one silent
                        // cookie refresh before marking SessionExpired (circuit breaker).
                        runCatching { block() }.getOrElse { secondError ->
                            if ((secondError as? Spotify.SpotifyException)?.statusCode == 401) {
                                val currentSpDc = context.dataStore.data.first()[SpotifySpDcKey].orEmpty()
                                val recovered =
                                    if (currentSpDc.isNotBlank()) {
                                        silentRefresher.tryRefresh(rejectedSpDc = currentSpDc)
                                    } else {
                                        null
                                    }
                                if (recovered != null) {
                                    val retryToken =
                                        refreshAccessToken(
                                            spDc = recovered.spDc,
                                            spKey = recovered.spKey,
                                            rejectedAccessToken = Spotify.accessToken,
                                            allowSilentCookieRecovery = false,
                                        )
                                    if (retryToken.isSuccess) {
                                        context.dataStore.edit { editPrefs ->
                                            editPrefs[SpotifySpDcKey] = recovered.spDc
                                            if (recovered.spKey.isNotBlank()) {
                                                editPrefs[SpotifySpKeyKey] = recovered.spKey
                                            } else {
                                                editPrefs.remove(SpotifySpKeyKey)
                                            }
                                        }
                                        return@getOrElse runCatching { block() }.getOrElse { thirdError ->
                                            if ((thirdError as? Spotify.SpotifyException)?.statusCode == 401) {
                                                markSessionExpired()
                                            }
                                            throw thirdError
                                        }
                                    }
                                }
                                markSessionExpired()
                            }
                            throw secondError
                        }
                    }
            }

        companion object {
            private const val TOKEN_EXPIRY_GRACE_MS = 60_000L
            private val spotifyCacheJson =
                Json {
                    ignoreUnknownKeys = true
                    encodeDefaults = true
                }
        }
    }

data class SpotifyAccountSession(
    val isAuthenticated: Boolean = false,
    val accountName: String = "",
    val accountAvatarUrl: String? = null,
)
