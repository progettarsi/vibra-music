/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.constants.SpotifyActiveAccountIdKey
import moe.rukamori.archivetune.constants.SpotifySessionExpiredKey
import moe.rukamori.archivetune.constants.SpotifySpDcKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.network.NetworkMonitor
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyLibraryRepository
import moe.rukamori.archivetune.spotify.models.SpotifyLibraryItem
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** A Spotify playlist folder mapped to its local Vibra playlist IDs. */
@Serializable
@Immutable
data class SpotifyResolvedFolder(
    val uri: String,
    val name: String,
    val spotifyPlaylistIds: List<String>,
    val localPlaylistIds: List<String> = emptyList(),
)

/** Flat display entry for rendering inline-expandable playlist folders inside a single LazyColumn. */
@Immutable
sealed interface LibraryPlaylistEntry {
    val stableKey: String

    data class RootPlaylist(val playlist: Playlist) : LibraryPlaylistEntry {
        override val stableKey: String = "lib_pl_${playlist.id}"
    }

    data class FolderHeader(
        val folder: SpotifyResolvedFolder,
        val children: List<Playlist>,
        val expanded: Boolean,
    ) : LibraryPlaylistEntry {
        override val stableKey: String = "lib_folder_${folder.uri}"
    }

    data class FolderChildPlaylist(
        val folderUri: String,
        val playlist: Playlist,
    ) : LibraryPlaylistEntry {
        override val stableKey: String = "lib_fpl_${folderUri}_${playlist.id}"
    }
}

/**
 * Pure helper that groups [playlists] into root playlists and inline-expandable Spotify folders
 * while keeping everything in a single flat list (no nested screens).
 *
 * - Playlists belonging to a folder are nested under that folder and omitted from root.
 * - Empty folders (no matched local playlists) are hidden.
 * - When [folders] is empty, returns every playlist as [LibraryPlaylistEntry.RootPlaylist].
 */
fun buildLibraryPlaylistEntries(
    playlists: List<Playlist>,
    folders: List<SpotifyResolvedFolder>,
    expandedFolderUris: Set<String>,
): List<LibraryPlaylistEntry> {
    if (playlists.isEmpty()) return emptyList()
    if (folders.isEmpty()) return playlists.map { LibraryPlaylistEntry.RootPlaylist(it) }

    val byId = playlists.associateBy { it.id }
    val claimedIds = HashSet<String>()
    val folderEntries = mutableListOf<Pair<SpotifyResolvedFolder, List<Playlist>>>()

    for (folder in folders) {
        val children =
            folder.localPlaylistIds
                .distinct()
                .mapNotNull { id -> byId[id]?.takeIf { claimedIds.add(id) } }
        if (children.isNotEmpty()) {
            folderEntries += folder to children
        }
    }

    if (folderEntries.isEmpty()) {
        return playlists.map { LibraryPlaylistEntry.RootPlaylist(it) }
    }

    val result = ArrayList<LibraryPlaylistEntry>(playlists.size + folderEntries.size)
    // Folders first (cleanly grouped), followed by unfoldered root playlists.
    for ((folder, children) in folderEntries) {
        val expanded = folder.uri in expandedFolderUris
        result += LibraryPlaylistEntry.FolderHeader(folder = folder, children = children, expanded = expanded)
        if (expanded) {
            children.forEach { child ->
                result += LibraryPlaylistEntry.FolderChildPlaylist(folderUri = folder.uri, playlist = child)
            }
        }
    }
    playlists.forEach { pl ->
        if (pl.id !in claimedIds) {
            result += LibraryPlaylistEntry.RootPlaylist(pl)
        }
    }
    return result
}

/**
 * Fetches and caches the user's Spotify playlist folder hierarchy via [Spotify.myLibraryNode]
 * and maps each folder's Spotify playlists to local Room playlist IDs.
 */
@Singleton
class SpotifyFolderRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val spotifyLibrary: SpotifyLibraryRepository,
        private val database: MusicDatabase,
        private val network: NetworkMonitor,
    ) {
        private val scope =
            CoroutineScope(
                SupervisorJob() + Dispatchers.IO + app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("SpotifyFolderRepository"),
            )
        private val refreshMutex = Mutex()
        private val json = Json { ignoreUnknownKeys = true }

        private val _folders = MutableStateFlow<List<SpotifyResolvedFolder>>(emptyList())
        val folders: StateFlow<List<SpotifyResolvedFolder>> = _folders.asStateFlow()

        @Volatile
        private var lastFetchedAt = 0L

        init {
            scope.launch {
                context.dataStore.data
                    .map { it[SpotifySpDcKey].orEmpty().isNotBlank() }
                    .distinctUntilChanged()
                    .collect { connected ->
                        if (!connected) {
                            _folders.value = emptyList()
                            lastFetchedAt = 0L
                            context.dataStore.edit { it.remove(FOLDERS_CACHE_KEY) }
                        } else {
                            restoreFromCache()
                            refresh(force = false)
                        }
                    }
            }
        }

        fun refresh(force: Boolean = false) {
            scope.launch {
                refreshInternal(force = force)
            }
        }

        private suspend fun restoreFromCache() {
            val raw = context.dataStore.data.first()[FOLDERS_CACHE_KEY].orEmpty()
            if (raw.isBlank()) return
            runCatching {
                json.decodeFromString(ListSerializer(SpotifyResolvedFolder.serializer()), raw)
            }.onSuccess { cached ->
                if (cached.isNotEmpty()) _folders.value = cached
            }
        }

        private suspend fun refreshInternal(force: Boolean) {
            if (!refreshMutex.tryLock()) return
            try {
                val prefs = context.dataStore.data.first()
                if (prefs[SpotifySpDcKey].isNullOrBlank()) return
                if (prefs[SpotifySessionExpiredKey] == true) return
                if (!network.isCurrentlyOnline()) return

                val now = System.currentTimeMillis()
                if (!force && _folders.value.isNotEmpty() && now - lastFetchedAt < MIN_REFRESH_INTERVAL_MS) {
                    return
                }

                val rootItems = fetchNodeItems(folderUri = null)
                val rawFolders = rootItems.filterIsInstance<SpotifyLibraryItem.Folder>()
                if (rawFolders.isEmpty()) {
                    // If the root itself came back empty while we had cached folders, preserve cache against API glitches.
                    if (rootItems.isEmpty() && _folders.value.isNotEmpty()) {
                        app.vibra.diagnostics.VibraHealthLogger.warn(
                            "LIBRARY_SYNC",
                            "SpotifyFolderRepository anti-wipe preserved ${_folders.value.size} cached folders on empty root",
                        )
                        return
                    }
                    _folders.value = emptyList()
                    lastFetchedAt = now
                    context.dataStore.edit { it.remove(FOLDERS_CACHE_KEY) }
                    return
                }

                val accountId = prefs[SpotifyActiveAccountIdKey].orEmpty()
                val linksBySpotifyId =
                    if (accountId.isNotBlank()) {
                        database.spotifySync.allPlaylistLinks(accountId).associate { it.spotifyPlaylistId to it.localPlaylistId }
                    } else {
                        emptyMap()
                    }

                val resolved =
                    rawFolders.mapNotNull { folderItem ->
                        val playlistIds = collectFolderPlaylistIds(folderItem.folder.uri, depth = 0)
                        if (playlistIds.isEmpty()) return@mapNotNull null
                        val localIds = playlistIds.mapNotNull { spId -> linksBySpotifyId[spId] }
                        SpotifyResolvedFolder(
                            uri = folderItem.folder.uri,
                            name = folderItem.folder.name,
                            spotifyPlaylistIds = playlistIds,
                            localPlaylistIds = localIds,
                        )
                    }

                _folders.value = resolved
                lastFetchedAt = System.currentTimeMillis()
                context.dataStore.edit { editPrefs ->
                    editPrefs[FOLDERS_CACHE_KEY] =
                        json.encodeToString(ListSerializer(SpotifyResolvedFolder.serializer()), resolved)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.d("SpotifyFolderRepository refresh skipped (%s)", e.javaClass.simpleName)
            } finally {
                refreshMutex.unlock()
            }
        }

        private suspend fun collectFolderPlaylistIds(
            folderUri: String,
            depth: Int,
        ): List<String> {
            if (depth > MAX_FOLDER_DEPTH) return emptyList()
            val items = fetchNodeItems(folderUri)
            val ids = ArrayList<String>(items.size)
            for (item in items) {
                when (item) {
                    is SpotifyLibraryItem.Playlist -> ids += item.playlist.id
                    is SpotifyLibraryItem.Folder -> ids += collectFolderPlaylistIds(item.folder.uri, depth + 1)
                }
            }
            return ids.distinct()
        }

        private suspend fun fetchNodeItems(folderUri: String?): List<SpotifyLibraryItem> {
            val out = mutableListOf<SpotifyLibraryItem>()
            var offset = 0
            while (true) {
                val page =
                    spotifyLibrary.withAuthenticatedCall {
                        Spotify.myLibraryNode(folderUri = folderUri, limit = 50, offset = offset).getOrThrow()
                    }
                val step = page.rawCount.coerceAtLeast(page.items.size)
                if (step <= 0) break
                out += page.items
                offset += step
                if (page.total > 0 && offset >= page.total) break
            }
            return out
        }

        companion object {
            private const val MAX_FOLDER_DEPTH = 2
            private const val MIN_REFRESH_INTERVAL_MS = 15 * 60 * 1_000L
            private val FOLDERS_CACHE_KEY = stringPreferencesKey("spotify_folders_cache_v1")
        }
    }
