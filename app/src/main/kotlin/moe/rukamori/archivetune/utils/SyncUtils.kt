/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.content.Context
import androidx.datastore.preferences.core.edit
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.library.CHANNEL
import app.vibra.library.LibraryActions
import app.vibra.library.LibrarySyncAntiWipeGuard
import app.vibra.library.MOVE
import app.vibra.library.PLAYLIST
import app.vibra.library.PlaylistEdit
import app.vibra.library.VIDEO
import app.vibra.library.isPlaylistCreationMarker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.SelectedYtmPlaylistsKey
import moe.rukamori.archivetune.constants.YtmSyncKey
import moe.rukamori.archivetune.db.DatabaseDao
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.PodcastEntity
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.PODCAST_LIBRARY_BROWSE_ID
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.utils.completed
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import timber.log.Timber
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

private const val SYNC_DATABASE_BATCH_SIZE = 900
private const val LIKED_SONG_ORDER_STEP_NANOS = 1_000_000L
private const val LIBRARY_SYNC_REMOTE_TIMEOUT_MS = 30_000L
class LibraryLoginRequiredException : IllegalStateException()

class LibrarySyncDisabledException : IllegalStateException()

@Singleton
class SyncUtils
    @Inject
    constructor(
        private val database: MusicDatabase,
        val libraryActions: LibraryActions,
        private val downloadUtil: moe.rukamori.archivetune.playback.DownloadUtil,
        private val listeningHistoryImporter: dagger.Lazy<app.vibra.stats.ListeningHistoryImporter>,
        @ApplicationContext private val context: Context,
    ) {
        private val syncScope =
            CoroutineScope(
                SupervisorJob() + Dispatchers.IO + VibraHealthLogger.exceptionHandler("SyncUtils"),
            )
        private val syncEnabled = MutableStateFlow(true)
        private val syncGeneration = AtomicLong(0L)

        private val syncMutex = Mutex()
        private val likedSongsSyncMutex = Mutex()
        private val playlistSyncMutex = Mutex()
        private val duplicateCleanupMutex = Mutex()
        private val podcastSyncMutex = Mutex()
        private val dbWriteSemaphore = Semaphore(2)

        init {
            syncScope.launch {
                context.dataStore.data
                    .map { it[YtmSyncKey] ?: true }
                    .distinctUntilChanged()
                    .collect { enabled ->
                        syncEnabled.value = enabled
                        if (!enabled) {
                            syncGeneration.incrementAndGet()
                        }
                    }
            }
        }

        suspend fun performFullSync(authoritative: Boolean = false, propagateFailures: Boolean = false) =
            withContext(Dispatchers.IO) {
                if (authoritative) {
                    syncGeneration.incrementAndGet()
                    syncMutex.lock()
                } else if (propagateFailures) {
                    syncMutex.lock()
                } else if (!syncMutex.tryLock()) {
                    Timber.d("Sync already in progress, skipping")
                    return@withContext
                }

                try {
                    if (!isLoggedIn()) {
                        if (propagateFailures) throw LibraryLoginRequiredException()
                        Timber.w("Skipping full sync - user not logged in")
                        return@withContext
                    }
                    if (!isYtmSyncEnabled()) {
                        if (propagateFailures) throw LibrarySyncDisabledException()
                        Timber.w("Skipping full sync - sync disabled")
                        return@withContext
                    }

                    val sessionVerified =
                        if (authoritative) {
                            YouTube.accountInfo().isSuccess.also { verified ->
                                if (!verified) {
                                    VibraHealthLogger.warn(
                                        "LIBRARY_SYNC",
                                        "performFullSync(authoritative=true): accountInfo verification failed; disabling authoritative removals",
                                    )
                                }
                            }
                        } else {
                            false
                        }
                    val effectiveAuthoritative = authoritative && sessionVerified

                    supervisorScope {
                        val songResults = listOf(
                            captureSyncFailure { syncLikedSongs(effectiveAuthoritative, propagateFailures = true, sessionVerified = sessionVerified) },
                            captureSyncFailure { syncLibrarySongs(effectiveAuthoritative, propagateFailures = true, sessionVerified = sessionVerified) },
                        )
                        val results = songResults + listOf(
                            async { captureSyncFailure { syncLikedAlbums(effectiveAuthoritative, propagateFailures = true, sessionVerified = sessionVerified) } },
                            async { captureSyncFailure { syncArtistsSubscriptions(effectiveAuthoritative, propagateFailures = true, sessionVerified = sessionVerified) } },
                            async { captureSyncFailure { syncSavedPlaylists(effectiveAuthoritative, propagateFailures = true, sessionVerified = sessionVerified) } },
                            async { captureSyncFailure { syncSavedPodcasts(effectiveAuthoritative, propagateFailures = true, sessionVerified = sessionVerified) } },
                        ).awaitAll()
                        results.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
                        if (!effectiveAuthoritative) syncAutoSyncPlaylists(propagateFailures)
                        syncScope.launch {
                            try {
                                listeningHistoryImporter.get().importYouTubeMusicHistory()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                VibraHealthLogger.warn("LIBRARY_SYNC", "importYouTubeMusicHistory failed: ${e.javaClass.simpleName}", e)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (propagateFailures) throw e
                    Timber.e(e, "Error during full sync")
                } finally {
                    syncMutex.unlock()
                }
            }

        suspend fun requireLibrarySyncEnabled() {
            if (!isLoggedIn()) throw LibraryLoginRequiredException()
            if (!isYtmSyncEnabled()) throw LibrarySyncDisabledException()
        }

        private suspend fun captureSyncFailure(block: suspend () -> Unit): Result<Unit> =
            try {
                block()
                Result.success(Unit)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.e(e, "Library category sync failed")
                Result.failure(e)
            }

        suspend fun cleanupDuplicatePlaylists() =
            withContext(Dispatchers.IO) {
                duplicateCleanupMutex.withLock {
                    val remappedIds = linkedMapOf<String, String>()
                    try {
                        // Vibra: read all remote-backed playlists (including unbookmarked copies) so
                        // PL/VLPL duplicates are merged without deleting bookmarked/auto-sync rows.
                        val allPlaylists = database.playlistsWithBrowseId()
                        val browseIdGroups =
                            allPlaylists
                                .filter { !it.playlist.browseId.isNullOrBlank() }
                                .groupBy {
                                    val raw = it.playlist.browseId!!
                                    app.vibra.library.normalizeRemotePlaylistBrowseId(raw).ifBlank { raw.trim() }
                                }
                                .filterValues { it.size >= 2 }
                        if (browseIdGroups.isEmpty()) return@withLock

                        val prefsSnapshot = context.dataStore.data.first()
                        val pinnedIds =
                            buildSet {
                                app.vibra.library
                                    .decodePinnedShelf(prefsSnapshot[app.vibra.library.ProfilePinnedShelfKey].orEmpty())
                                    .asSequence()
                                    .filter { it.kind == app.vibra.library.PinnedItemKind.Playlist }
                                    .mapTo(this) { it.id }
                                addAll(
                                    app.vibra.library.decodePinnedPlaylists(
                                        prefsSnapshot[app.vibra.library.PinnedPlaylistsKey].orEmpty(),
                                    ),
                                )
                            }

                        val refresh = libraryActions.refreshSnapshot()
                        val protectSince = libraryActions.protectionSince(refresh)

                        for (browseId in browseIdGroups.keys) {
                            val groupRemap =
                                database.withTransaction {
                                    app.vibra.library.mergeDuplicatePlaylistGroupInTx(
                                        dao = this,
                                        normalizedBrowseId = browseId,
                                        pinnedIds = pinnedIds,
                                        isProtected = { freshGroup ->
                                            if (refresh.account != null && !libraryActions.isCurrent(refresh)) {
                                                true
                                            } else {
                                                val groupIds = freshGroup.map { it.id }
                                                freshGroup.any {
                                                    libraryActions.protectsPlaylist(refresh, it.id, browseId) ||
                                                        libraryActions.protects(refresh, it.id, PLAYLIST, browseId) ||
                                                        libraryActions.protects(refresh, it.id, PLAYLIST, "VL$browseId")
                                                } ||
                                                    libraryActions.hasPendingPlaylistContents(groupIds, browseId) ||
                                                    database.spotifySync.hasProtectedPlaylistOutbox(groupIds, protectSince)
                                            }
                                        },
                                        remapSpotifyLinks = { fromId, toId ->
                                            database.spotifySync.remapPlaylistLinkLocalId(fromId, toId)
                                        },
                                    )
                                }
                            remappedIds.putAll(groupRemap)
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Timber.e(e, "Error cleaning up duplicate playlists")
                    } finally {
                        // Vibra: flush pin & cover-style remaps for any already-committed DB merges even on cancel/partial error.
                        if (remappedIds.isNotEmpty()) {
                            withContext(NonCancellable) {
                                runCatching {
                                    context.dataStore.edit { prefs ->
                                        val rawShelf = prefs[app.vibra.library.ProfilePinnedShelfKey].orEmpty()
                                        if (rawShelf.isNotBlank()) {
                                            val currentShelf = app.vibra.library.decodePinnedShelf(rawShelf)
                                            val updatedShelf =
                                                app.vibra.library.remapPinnedShelfPlaylistIds(currentShelf, remappedIds)
                                            if (updatedShelf != currentShelf) {
                                                prefs[app.vibra.library.ProfilePinnedShelfKey] =
                                                    app.vibra.library.encodePinnedShelf(updatedShelf)
                                            }
                                        }
                                        val rawPinned = prefs[app.vibra.library.PinnedPlaylistsKey].orEmpty()
                                        if (rawPinned.isNotBlank()) {
                                            val currentPinned = app.vibra.library.decodePinnedPlaylists(rawPinned)
                                            val updatedPinned =
                                                app.vibra.library.remapPinnedPlaylistIds(currentPinned, remappedIds)
                                            if (updatedPinned != currentPinned) {
                                                prefs[app.vibra.library.PinnedPlaylistsKey] =
                                                    app.vibra.library.encodePinnedPlaylists(updatedPinned)
                                            }
                                        }
                                        remappedIds.forEach { (fromId, toId) ->
                                            val fromKey = app.vibra.ui.components.playlistCoverStyleKey(fromId)
                                            val toKey = app.vibra.ui.components.playlistCoverStyleKey(toId)
                                            val donorStyle = prefs[fromKey]
                                            if (donorStyle != null) {
                                                if (prefs[toKey] == null) {
                                                    prefs[toKey] = donorStyle
                                                }
                                                prefs.remove(fromKey)
                                            }
                                        }
                                    }
                                }.onFailure { remapError ->
                                    Timber.e(remapError, "Error remapping playlist pins after duplicate cleanup")
                                }
                            }
                        }
                    }
                }
            }

        private fun canonicalPlaylistCopies(playlists: List<Playlist>): List<Playlist> =
            playlists
                .groupBy { playlist ->
                    // Vibra: canonicalize optional VL prefix so auto-sync doesn't double-sync legacy rows.
                    playlist.playlist.browseId?.let { raw ->
                        app.vibra.library.normalizeRemotePlaylistBrowseId(raw).ifBlank { raw.trim() }
                    } ?: playlist.id
                }
                .values
                .map { copies ->
                    copies.reduce { current, candidate ->
                        app.vibra.library.preferredPlaylistCopy(current, candidate)
                    }
                }

        private suspend fun isLoggedIn(): Boolean {
            val cookie =
                context.dataStore.data
                    .map { it[InnerTubeCookieKey] }
                    .first()
            return hasYouTubeLoginCookie(cookie)
        }

        private suspend fun isYtmSyncEnabled(): Boolean {
            val enabled =
                context.dataStore.data
                    .map { it[YtmSyncKey] ?: true }
                    .first()
            syncEnabled.value = enabled
            if (!enabled) {
                syncGeneration.incrementAndGet()
            }
            return enabled
        }

        private fun isSyncStillEnabled(gen: Long): Boolean = syncEnabled.value && syncGeneration.get() == gen

        suspend fun syncLikedSongs(
            authoritative: Boolean = false,
            propagateFailures: Boolean = false,
            sessionVerified: Boolean = authoritative,
        ) {
            if (authoritative || propagateFailures) {
                likedSongsSyncMutex.withLock {
                    syncLikedSongsInternal(
                        authoritative = authoritative,
                        propagateFailures = propagateFailures,
                        sessionVerified = sessionVerified,
                    )
                }
                return
            }

            if (!likedSongsSyncMutex.tryLock()) {
                Timber.d("syncLikedSongs: Sync already in progress, skipping")
                return
            }

            try {
                syncLikedSongsInternal(
                    authoritative = false,
                    propagateFailures = propagateFailures,
                    sessionVerified = sessionVerified,
                )
            } finally {
                likedSongsSyncMutex.unlock()
            }
        }

        private suspend fun syncLikedSongsInternal(
            authoritative: Boolean,
            propagateFailures: Boolean,
            sessionVerified: Boolean,
        ) = coroutineScope {
                if (!isLoggedIn()) {
                    if (propagateFailures) throw LibraryLoginRequiredException()
                    Timber.w("Skipping syncLikedSongs - user not logged in")
                    return@coroutineScope
                }
                if (!isYtmSyncEnabled()) {
                    if (propagateFailures) throw LibrarySyncDisabledException()
                    Timber.w("Skipping syncLikedSongs - sync disabled")
                    return@coroutineScope
                }
                val refresh = libraryActions.refreshSnapshot()
                val gen = syncGeneration.get()
                (withTimeoutOrNull(LIBRARY_SYNC_REMOTE_TIMEOUT_MS) {
                    YouTube
                        .library("VLLM")
                        .completed()
                } ?: Result.failure(java.net.SocketTimeoutException("syncLikedSongs timed out after ${LIBRARY_SYNC_REMOTE_TIMEOUT_MS}ms")))
                    .onSuccess { page ->
                        if (!isSyncStillEnabled(gen) || !libraryActions.isCurrent(refresh)) return@onSuccess
                        val rawRemoteSongs = page.items.filterIsInstance<SongItem>().distinctBy { song -> song.id }
                        if (rawRemoteSongs.isEmpty() && !authoritative) {
                            Timber.w("syncLikedSongs: Remote playlist is empty")
                            return@onSuccess
                        }
                        val remoteSongs = rawRemoteSongs
                        val remoteIds = remoteSongs.map { it.id }.toSet()
                        val existingLikedDates =
                            remoteIds
                                .chunked(SYNC_DATABASE_BATCH_SIZE)
                                .flatMap { songIds -> database.likedSongDates(songIds) }
                                .mapNotNull { song ->
                                    song.likedDate?.let { likedDate -> song.id to likedDate }
                                }.toMap()
                        if (authoritative) {
                            val localLikedSongs = database.likedSongsByNameAsc().first()
                            if (!isSyncStillEnabled(gen)) return@onSuccess
                            val importedSpotifyLikes =
                                app.vibra.spotify.activeSpotifyProtectedLocalIds(
                                    context,
                                    database,
                                    app.vibra.spotify.db.SpotifyRemoteState.KIND_LIKED_TRACK,
                                ) + database.spotifyImportedIds("liked")
                            val staleLikedSongs =
                                localLikedSongs
                                    .asSequence()
                                    .map { it.song }
                                    .filterNot { it.isLocal }
                                    .filterNot { it.id in remoteIds }
                                    .filterNot { it.id in importedSpotifyLikes }
                                    .map { it.copy(liked = false, likedDate = null) }
                                    .toList()
                            if (staleLikedSongs.isNotEmpty()) {
                                val allowRemoval =
                                    LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                                        localCount = localLikedSongs.size,
                                        remoteCount = remoteSongs.size,
                                        staleCount = staleLikedSongs.size,
                                        authoritative = authoritative,
                                        sessionVerified = sessionVerified,
                                    )
                                if (allowRemoval) {
                                    database.withTransaction {
                                        staleLikedSongs.forEach { staleSong ->
                                            if (libraryActions.isCurrent(refresh) && !libraryActions.protects(refresh, staleSong.id, VIDEO)) {
                                                update(staleSong)
                                            }
                                        }
                                    }
                                } else {
                                    VibraHealthLogger.warn(
                                        "LIBRARY_SYNC",
                                        "syncLikedSongs anti-wipe blocked stale removal (local=${localLikedSongs.size}, remote=${remoteSongs.size}, stale=${staleLikedSongs.size})",
                                    )
                                }
                            }
                        }
                        val likedSongTimestamps =
                            reconcileLikedSongTimestamps(
                                songIds = remoteSongs.map { song -> song.id },
                                existingLikedDates = existingLikedDates,
                                fallbackTimestamp = LocalDateTime.now(),
                            )

                        remoteSongs.forEachIndexed { index, song ->
                            val timestamp = likedSongTimestamps[index]
                            launch {
                                if (!isSyncStillEnabled(gen)) return@launch
                                dbWriteSemaphore.withPermit {
                                    if (!isSyncStillEnabled(gen)) return@withPermit
                                    val dbSong = database.song(song.id).firstOrNull()
                                    val mediaMetadata = song.toMediaMetadata()
                                    database.withTransaction {
                                        if (!isSyncStillEnabled(gen)) return@withTransaction
                                        if (!libraryActions.isCurrent(refresh) || libraryActions.protects(refresh, song.id, VIDEO)) return@withTransaction
                                        if (dbSong == null) {
                                            insert(mediaMetadata) { it.copy(liked = true, likedDate = timestamp) }
                                        } else {
                                            update(dbSong, mediaMetadata)
                                            if (!dbSong.song.liked || dbSong.song.likedDate != timestamp) {
                                                getSongByIdBlocking(song.id)?.song?.let { refreshedSong ->
                                                    update(refreshedSong.copy(liked = true, likedDate = timestamp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }.onFailure { e ->
                        if (e is CancellationException || propagateFailures) throw e
                        Timber.e(e, "syncLikedSongs: Failed to sync liked songs")
                    }
            }

        suspend fun syncLibrarySongs(
            authoritative: Boolean = false,
            propagateFailures: Boolean = false,
            sessionVerified: Boolean = authoritative,
        ) = coroutineScope {
                if (!isLoggedIn()) {
                    if (propagateFailures) throw LibraryLoginRequiredException()
                    Timber.w("Skipping syncLibrarySongs - user not logged in")
                    return@coroutineScope
                }
                if (!isYtmSyncEnabled()) {
                    if (propagateFailures) throw LibrarySyncDisabledException()
                    Timber.w("Skipping syncLibrarySongs - sync disabled")
                    return@coroutineScope
                }
                val refresh = libraryActions.refreshSnapshot()
                val gen = syncGeneration.get()
                (withTimeoutOrNull(LIBRARY_SYNC_REMOTE_TIMEOUT_MS) {
                    YouTube
                        .library("FEmusic_liked_videos")
                        .completed()
                } ?: Result.failure(java.net.SocketTimeoutException("syncLibrarySongs timed out after ${LIBRARY_SYNC_REMOTE_TIMEOUT_MS}ms")))
                    .onSuccess { page ->
                        if (!isSyncStillEnabled(gen) || !libraryActions.isCurrent(refresh)) return@onSuccess
                        val rawRemoteSongs = page.items.filterIsInstance<SongItem>().reversed()
                        if (rawRemoteSongs.isEmpty() && !authoritative) {
                            Timber.w("syncLibrarySongs: Remote library is empty")
                            return@onSuccess
                        }
                        val remoteSongs = rawRemoteSongs
                        val remoteIds = remoteSongs.map { it.id }.toSet()
                        if (authoritative) {
                            val localSongs = database.songsByNameAsc().first()
                            val importedSpotifyLikes =
                                app.vibra.spotify.activeSpotifyProtectedLocalIds(
                                    context,
                                    database,
                                    app.vibra.spotify.db.SpotifyRemoteState.KIND_LIKED_TRACK,
                                ) + database.spotifyImportedIds("liked")

                            if (!isSyncStillEnabled(gen)) return@onSuccess
                            val staleLibrarySongs =
                                localSongs
                                    .asSequence()
                                    .filterNot { it.song.isLocal }
                                    .filterNot { it.id in remoteIds }
                                    .filterNot { it.id in importedSpotifyLikes }
                                    .map { it.song.copy(inLibrary = null) }
                                    .toList()
                            if (staleLibrarySongs.isNotEmpty()) {
                                val allowRemoval =
                                    LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                                        localCount = localSongs.size,
                                        remoteCount = remoteSongs.size,
                                        staleCount = staleLibrarySongs.size,
                                        authoritative = authoritative,
                                        sessionVerified = sessionVerified,
                                    )
                                if (allowRemoval) {
                                    database.withTransaction {
                                        staleLibrarySongs.forEach { staleSong ->
                                            if (libraryActions.isCurrent(refresh) && !libraryActions.protects(refresh, staleSong.id, VIDEO)) {
                                                update(staleSong)
                                            }
                                        }
                                    }
                                } else {
                                    VibraHealthLogger.warn(
                                        "LIBRARY_SYNC",
                                        "syncLibrarySongs anti-wipe blocked stale removal (local=${localSongs.size}, remote=${remoteSongs.size}, stale=${staleLibrarySongs.size})",
                                    )
                                }
                            }
                        }

                        remoteSongs.forEach { song ->
                            launch {
                                if (!isSyncStillEnabled(gen)) return@launch
                                dbWriteSemaphore.withPermit {
                                    if (!isSyncStillEnabled(gen)) return@withPermit
                                    val dbSong = database.song(song.id).firstOrNull()
                                    val mediaMetadata = song.toMediaMetadata()
                                    database.withTransaction {
                                        if (!isSyncStillEnabled(gen)) return@withTransaction
                                        if (!libraryActions.isCurrent(refresh) || libraryActions.protects(refresh, song.id, VIDEO)) return@withTransaction
                                        if (dbSong == null) {
                                            insert(mediaMetadata) { it.toggleLibrary() }
                                        } else {
                                            update(dbSong, mediaMetadata)
                                            if (dbSong.song.inLibrary == null) {
                                                getSongByIdBlocking(song.id)?.song?.let { refreshedSong ->
                                                    update(refreshedSong.toggleLibrary())
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }.onFailure { e ->
                        if (e is CancellationException || propagateFailures) throw e
                        Timber.e(e, "syncLibrarySongs: Failed to sync library songs")
                    }
            }

        suspend fun syncLikedAlbums(
            authoritative: Boolean = false,
            propagateFailures: Boolean = false,
            sessionVerified: Boolean = authoritative,
        ) = coroutineScope {
                if (!isLoggedIn()) {
                    if (propagateFailures) throw LibraryLoginRequiredException()
                    Timber.w("Skipping syncLikedAlbums - user not logged in")
                    return@coroutineScope
                }
                if (!isYtmSyncEnabled()) {
                    if (propagateFailures) throw LibrarySyncDisabledException()
                    Timber.w("Skipping syncLikedAlbums - sync disabled")
                    return@coroutineScope
                }
                val refresh = libraryActions.refreshSnapshot()
                val gen = syncGeneration.get()
                (withTimeoutOrNull(LIBRARY_SYNC_REMOTE_TIMEOUT_MS) {
                    YouTube
                        .library("FEmusic_liked_albums")
                        .completed()
                } ?: Result.failure(java.net.SocketTimeoutException("syncLikedAlbums timed out after ${LIBRARY_SYNC_REMOTE_TIMEOUT_MS}ms")))
                    .onSuccess { page ->
                        if (!isSyncStillEnabled(gen) || !libraryActions.isCurrent(refresh)) return@onSuccess
                        val remoteAlbums = page.items.filterIsInstance<AlbumItem>().reversed()
                        if (remoteAlbums.isEmpty() && !authoritative) {
                            Timber.w("syncLikedAlbums: No liked albums found")
                            return@onSuccess
                        }
                        val remoteIds = remoteAlbums.map { it.id }.toSet()
                        if (authoritative) {
                            val localAlbums = database.albumsLikedByNameAsc().first()
                            val protectedSpotifyAlbums =
                                app.vibra.spotify.activeSpotifyProtectedLocalIds(
                                    context,
                                    database,
                                    app.vibra.spotify.db.SpotifyRemoteState.KIND_ALBUM,
                                )

                            if (!isSyncStillEnabled(gen)) return@onSuccess
                            val staleAlbums =
                                localAlbums
                                    .asSequence()
                                    .filterNot { it.album.isLocal }
                                    .filterNot { it.id in remoteIds }
                                    .filterNot { it.id in protectedSpotifyAlbums }
                                    .map { it.album.localToggleLike() }
                                    .toList()
                            if (staleAlbums.isNotEmpty()) {
                                val allowRemoval =
                                    LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                                        localCount = localAlbums.size,
                                        remoteCount = remoteAlbums.size,
                                        staleCount = staleAlbums.size,
                                        authoritative = authoritative,
                                        sessionVerified = sessionVerified,
                                    )
                                if (allowRemoval) {
                                    database.withTransaction {
                                        if (!libraryActions.isCurrent(refresh)) return@withTransaction
                                        staleAlbums.forEach {
                                            if (!libraryActions.protects(refresh, it.id, PLAYLIST, it.playlistId)) update(it)
                                        }
                                    }
                                } else {
                                    VibraHealthLogger.warn(
                                        "LIBRARY_SYNC",
                                        "syncLikedAlbums anti-wipe blocked stale removal (local=${localAlbums.size}, remote=${remoteAlbums.size}, stale=${staleAlbums.size})",
                                    )
                                }
                            }
                        }

                        remoteAlbums.forEach { album ->
                            launch {
                                if (!isSyncStillEnabled(gen)) return@launch
                                // Perform remote metadata HTTP fetch OUTSIDE dbWriteSemaphore so slow networks never starve Room writes.
                                val needsMetadata = database.libraryAlbumEntity(album.id) == null
                                val page = if (needsMetadata) YouTube.album(album.browseId) else Result.success(null)
                                if (!isSyncStillEnabled(gen)) return@launch
                                page.onSuccess { albumPage ->
                                    dbWriteSemaphore.withPermit {
                                        if (!isSyncStillEnabled(gen)) return@withPermit
                                        database.withTransaction {
                                            if (!isSyncStillEnabled(gen) || !libraryActions.isCurrent(refresh) ||
                                                libraryActions.protects(refresh, album.id, PLAYLIST, album.playlistId)
                                            ) return@withTransaction
                                            if (libraryAlbumEntity(album.id) == null && albumPage != null) insert(albumPage)
                                            val current = libraryAlbumEntity(album.id)
                                            if (current != null && current.bookmarkedAt == null) {
                                                update(current.localToggleLike())
                                            }
                                        }
                                    }
                                }.onFailure { e ->
                                    if (e is CancellationException || propagateFailures) throw e
                                    Timber.w("syncLikedAlbums: Failed to fetch album ${album.id}", e)
                                }
                            }
                        }
                    }.onFailure { e ->
                        if (e is CancellationException || propagateFailures) throw e
                        Timber.e(e, "syncLikedAlbums: Failed to sync liked albums")
                    }
            }

        suspend fun syncArtistsSubscriptions(
            authoritative: Boolean = false,
            propagateFailures: Boolean = false,
            sessionVerified: Boolean = authoritative,
        ) = coroutineScope {
                if (!isLoggedIn()) {
                    if (propagateFailures) throw LibraryLoginRequiredException()
                    Timber.w("Skipping syncArtistsSubscriptions - user not logged in")
                    return@coroutineScope
                }
                if (!isYtmSyncEnabled()) {
                    if (propagateFailures) throw LibrarySyncDisabledException()
                    Timber.w("Skipping syncArtistsSubscriptions - sync disabled")
                    return@coroutineScope
                }
                val refresh = libraryActions.refreshSnapshot()
                val gen = syncGeneration.get()
                (withTimeoutOrNull(LIBRARY_SYNC_REMOTE_TIMEOUT_MS) {
                    YouTube
                        .library("FEmusic_library_corpus_artists")
                        .completed()
                } ?: Result.failure(java.net.SocketTimeoutException("syncArtistsSubscriptions timed out after ${LIBRARY_SYNC_REMOTE_TIMEOUT_MS}ms")))
                    .onSuccess { page ->
                        if (!isSyncStillEnabled(gen) || !libraryActions.isCurrent(refresh)) return@onSuccess
                        val remoteArtists = page.items.filterIsInstance<ArtistItem>().distinctBy { it.id }
                        if (remoteArtists.isEmpty() && !authoritative) {
                            Timber.w("syncArtistsSubscriptions: No artist subscriptions found")
                            return@onSuccess
                        }
                        val now = LocalDateTime.now()
                        val remoteIds = remoteArtists.map { it.id }.toSet()
                        if (authoritative) {
                            val localArtists = database.artistsBookmarkedByNameAsc().first()

                            if (!isSyncStillEnabled(gen)) return@onSuccess
                            val importedSpotifyArtists =
                                app.vibra.spotify.activeSpotifyProtectedLocalIds(
                                    context,
                                    database,
                                    app.vibra.spotify.db.SpotifyRemoteState.KIND_ARTIST,
                                ) + database.spotifyImportedIds("artist")
                            val staleArtists =
                                localArtists
                                    .asSequence()
                                    .filterNot { it.artist.isLocal }
                                    .filterNot { it.id in remoteIds }
                                    .filterNot { it.id in importedSpotifyArtists }
                                    .map { it.artist.copy(bookmarkedAt = null, lastUpdateTime = now) }
                                    .toList()
                            if (staleArtists.isNotEmpty()) {
                                val allowRemoval =
                                    LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                                        localCount = localArtists.size,
                                        remoteCount = remoteArtists.size,
                                        staleCount = staleArtists.size,
                                        authoritative = authoritative,
                                        sessionVerified = sessionVerified,
                                    )
                                if (allowRemoval) {
                                    database.withTransaction {
                                        if (!libraryActions.isCurrent(refresh)) return@withTransaction
                                        staleArtists.forEach {
                                            if (!libraryActions.protects(refresh, it.id, CHANNEL, it.channelId)) update(it)
                                        }
                                    }
                                } else {
                                    VibraHealthLogger.warn(
                                        "LIBRARY_SYNC",
                                        "syncArtistsSubscriptions anti-wipe blocked stale removal (local=${localArtists.size}, remote=${remoteArtists.size}, stale=${staleArtists.size})",
                                    )
                                }
                            }
                        }

                        remoteArtists.forEachIndexed { index, artist ->
                            launch {
                                if (!isSyncStillEnabled(gen)) return@launch
                                dbWriteSemaphore.withPermit {
                                    if (!isSyncStillEnabled(gen)) return@withPermit
                                    val bookmarkedAt = now.minusSeconds(index.toLong())
                                    database.withTransaction {
                                        if (!isSyncStillEnabled(gen)) return@withTransaction
                                        if (!libraryActions.isCurrent(refresh) ||
                                            libraryActions.protects(refresh, artist.id, CHANNEL, artist.channelId)
                                        ) return@withTransaction
                                        val dbArtist = getArtistById(artist.id)
                                        if (dbArtist == null) {
                                            insert(
                                                ArtistEntity(
                                                    id = artist.id,
                                                    name = artist.title,
                                                    thumbnailUrl = artist.thumbnail,
                                                    channelId = artist.channelId,
                                                    bookmarkedAt = bookmarkedAt,
                                                ),
                                            )
                                        } else {
                                            val existing = dbArtist
                                            val syncedThumbnail = artist.thumbnail ?: existing.thumbnailUrl
                                            val syncedChannelId = artist.channelId ?: existing.channelId
                                            val metadataChanged =
                                                existing.name != artist.title ||
                                                    existing.thumbnailUrl != syncedThumbnail ||
                                                    existing.channelId != syncedChannelId
                                            val needsBookmark = existing.bookmarkedAt == null

                                            if (metadataChanged || needsBookmark) {
                                                update(
                                                    existing.copy(
                                                        name = artist.title,
                                                        thumbnailUrl = syncedThumbnail,
                                                        channelId = syncedChannelId,
                                                        lastUpdateTime = now,
                                                        bookmarkedAt = existing.bookmarkedAt ?: bookmarkedAt,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }.onFailure { e ->
                        if (e is CancellationException || propagateFailures) throw e
                        Timber.e(e, "syncArtistsSubscriptions: Failed to sync artist subscriptions")
                    }
            }

        suspend fun syncSavedPlaylists(
            authoritative: Boolean = false,
            propagateFailures: Boolean = false,
            sessionVerified: Boolean = authoritative,
        ) = playlistSyncMutex.withLock {
                if (!isLoggedIn()) {
                    if (propagateFailures) throw LibraryLoginRequiredException()
                    Timber.w("Skipping syncSavedPlaylists - user not logged in")
                    return@withLock
                }
                if (!isYtmSyncEnabled()) {
                    if (propagateFailures) throw LibrarySyncDisabledException()
                    Timber.w("Skipping syncSavedPlaylists - sync disabled")
                    return@withLock
                }

                cleanupDuplicatePlaylists()

                val refresh = libraryActions.refreshSnapshot()
                val gen = syncGeneration.get()

                (withTimeoutOrNull(LIBRARY_SYNC_REMOTE_TIMEOUT_MS) {
                    libraryActions.withRefreshAuth(refresh) { YouTube.library("FEmusic_liked_playlists").completed() }
                } ?: Result.failure(java.net.SocketTimeoutException("syncSavedPlaylists timed out after ${LIBRARY_SYNC_REMOTE_TIMEOUT_MS}ms")))
                    .onSuccess { page ->
                        if (!isSyncStillEnabled(gen) || !libraryActions.isCurrent(refresh)) return@onSuccess
                        val remotePlaylists =
                            page.items
                                .filterIsInstance<PlaylistItem>()
                                .map { item ->
                                    // Vibra: normalize optional VL prefix so remote IDs align with canonical local rows.
                                    val normalizedId = app.vibra.library.normalizeRemotePlaylistBrowseId(item.id).ifBlank { item.id }
                                    if (normalizedId == item.id) item else item.copy(id = normalizedId)
                                }
                                .filterNot { it.id == "LM" || it.id == "SE" || isPlaylistCreationMarker(it.title) }
                                .reversed()

                        if (remotePlaylists.isEmpty() && !authoritative) {
                            Timber.w("syncSavedPlaylists: No playlists found")
                            return@onSuccess
                        }

                        val selectedCsv = context.dataStore.data.first()[SelectedYtmPlaylistsKey] ?: ""
                        val selectedIds =
                            selectedCsv
                                .split(',')
                                .map { app.vibra.library.normalizeRemotePlaylistBrowseId(it) }
                                .filter { it.isNotEmpty() }
                                .toSet()

                        val localPlaylists = database.playlistsByNameAsc().first()
                        if (!isSyncStillEnabled(gen)) return@onSuccess

                        val now = LocalDateTime.now()
                        val remoteLikedIds = remotePlaylists.map { it.id }.toSet()

                        val linkedSpotifyPlaylists = app.vibra.spotify.activeSpotifyLinkedLocalPlaylistIds(context, database)
                        val localRemoteBackedCount = localPlaylists.count { it.playlist.browseId != null }
                        val stalePlaylists =
                            localPlaylists
                                .asSequence()
                                .map { it.playlist }
                                .filter { it.browseId != null }
                                .filter { local ->
                                    val normalizedLocal =
                                        local.browseId?.let { raw ->
                                            app.vibra.library.normalizeRemotePlaylistBrowseId(raw).ifBlank { raw }
                                        }
                                    normalizedLocal !in remoteLikedIds
                                }
                                .toList()
                        if (stalePlaylists.isNotEmpty()) {
                            val allowRemoval =
                                LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                                    localCount = localRemoteBackedCount,
                                    remoteCount = remotePlaylists.size,
                                    staleCount = stalePlaylists.size,
                                    authoritative = authoritative,
                                    sessionVerified = sessionVerified,
                                )
                            if (allowRemoval) {
                                database.withTransaction {
                                    if (!libraryActions.isCurrent(refresh)) return@withTransaction
                                    stalePlaylists.forEach { stale ->
                                        val latest = getPlaylistById(stale.id)?.playlist ?: return@forEach
                                        if (latest.browseId == stale.browseId &&
                                            !libraryActions.protects(refresh, stale.id, PLAYLIST, stale.browseId) &&
                                            !libraryActions.protectsPlaylist(refresh, stale.id, stale.browseId)
                                        ) {
                                            // Vibra: if this playlist is fused with Spotify, detach YTM browseId instead of hiding it.
                                            if (latest.id in linkedSpotifyPlaylists) {
                                                update(latest.copy(browseId = null, lastUpdateTime = now))
                                            } else {
                                                update(latest.copy(bookmarkedAt = null, lastUpdateTime = now))
                                            }
                                        }
                                    }
                                }
                            } else {
                                VibraHealthLogger.warn(
                                    "LIBRARY_SYNC",
                                    "syncSavedPlaylists anti-wipe blocked mass hide (localRemote=$localRemoteBackedCount, remote=${remotePlaylists.size}, stale=${stalePlaylists.size}, authoritative=$authoritative)",
                                )
                            }
                        }

                        val localPlaylistIdByBrowseId = HashMap<String, String>(remotePlaylists.size)
                        for (playlist in remotePlaylists) {
                            if (!isSyncStillEnabled(gen)) return@onSuccess
                            try {
                                database.withTransaction {
                                    // Vibra: match canonical and legacy VL-prefixed browseId rows.
                                    val existingPlaylist =
                                        playlistEntityByBrowseId(playlist.id)
                                            ?: playlistEntityByBrowseId("VL${playlist.id}")
                                    val localId = existingPlaylist?.id ?: playlist.id
                                    if (!libraryActions.isCurrent(refresh) ||
                                        libraryActions.protects(refresh, localId, PLAYLIST, playlist.id) ||
                                        libraryActions.protectsPlaylist(refresh, localId, playlist.id)
                                    ) return@withTransaction
                                    if (existingPlaylist == null) {
                                        val playlistEntity =
                                            PlaylistEntity(
                                                name = playlist.title,
                                                browseId = playlist.id,
                                                thumbnailUrl = playlist.thumbnail,
                                                isEditable = playlist.isEditable,
                                                bookmarkedAt = now,
                                                // Vibra: parse localized song counts with thousands separators.
                                                remoteSongCount = app.vibra.library.parseRemoteSongCount(playlist.songCountText),
                                                playEndpointParams = playlist.playEndpoint?.params,
                                                shuffleEndpointParams = playlist.shuffleEndpoint?.params,
                                                radioEndpointParams = playlist.radioEndpoint?.params,
                                            )
                                        insert(playlistEntity)
                                        localPlaylistIdByBrowseId[playlist.id] = playlistEntity.id
                                        Timber.d("syncSavedPlaylists: Created new playlist ${playlist.title} (${playlist.id})")
                                    } else {
                                        val likedEntity =
                                            if (existingPlaylist.bookmarkedAt == null) {
                                                existingPlaylist.copy(bookmarkedAt = now, lastUpdateTime = now)
                                            } else {
                                                existingPlaylist
                                            }
                                        update(likedEntity, playlist)
                                        localPlaylistIdByBrowseId[playlist.id] = likedEntity.id
                                        Timber.d("syncSavedPlaylists: Updated existing playlist ${playlist.title} (${playlist.id})")
                                    }
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException || propagateFailures) throw e
                                Timber.e(e, "syncSavedPlaylists: Failed to upsert playlist ${playlist.title}")
                            }
                        }

                        val playlistsToSync =
                            if (selectedIds.isNotEmpty()) remotePlaylists.filter { it.id in selectedIds } else remotePlaylists
                        if (selectedIds.isNotEmpty() && playlistsToSync.isEmpty()) {
                            Timber.w(
                                "syncSavedPlaylists: Selected playlists not found in remote library; skipping song sync (selected=${selectedIds.size}, remote=${remotePlaylists.size})",
                            )
                        }

                        // Vibra: never abort the whole playlist track-sync loop on a single failing playlist
                        // (e.g. a private/unavailable/special playlist), otherwise all remaining playlists stay empty.
                        var syncedPlaylists = 0
                        var firstPlaylistFailure: Exception? = null
                        for (playlist in playlistsToSync) {
                            if (!isSyncStillEnabled(gen)) return@onSuccess
                            try {
                                val playlistId =
                                    localPlaylistIdByBrowseId[playlist.id]
                                        ?: database
                                            .playlistByBrowseId(playlist.id)
                                            .firstOrNull()
                                            ?.playlist
                                            ?.id
                                        ?: continue
                                syncPlaylist(
                                    browseId = playlist.id,
                                    playlistId = playlistId,
                                    authoritative = authoritative,
                                    propagateFailures = true,
                                )
                                syncedPlaylists += 1
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                if (firstPlaylistFailure == null) firstPlaylistFailure = e
                                // Vibra: log once at batch level (syncPlaylist skips duplicate warn when propagateFailures=true).
                                VibraHealthLogger.warn(
                                    "LIBRARY_SYNC",
                                    "syncSavedPlaylists: playlist ${playlist.id} failed (${e.javaClass.simpleName}: ${e.message})",
                                )
                                Timber.e(e, "Failed to sync playlist ${playlist.title}")
                            }
                        }
                        // Vibra: every playlist was attempted above; surface partial failures so callers can retry.
                        if (propagateFailures && firstPlaylistFailure != null) {
                            throw firstPlaylistFailure
                        }
                    }.onFailure { e ->
                        if (e is CancellationException || propagateFailures) throw e
                        Timber.e(e, "syncSavedPlaylists: Failed to fetch playlists from YouTube")
                    }
            }

        suspend fun syncSavedPodcasts(
            authoritative: Boolean = false,
            propagateFailures: Boolean = false,
            sessionVerified: Boolean = authoritative,
        ) = podcastSyncMutex.withLock {
                if (!isLoggedIn()) {
                    if (propagateFailures) throw LibraryLoginRequiredException()
                    return@withLock
                }
                if (!isYtmSyncEnabled()) {
                    if (propagateFailures) throw LibrarySyncDisabledException()
                    return@withLock
                }

                val refresh = libraryActions.refreshSnapshot()
                try {
                    val remotePodcasts =
                        (withTimeoutOrNull(LIBRARY_SYNC_REMOTE_TIMEOUT_MS) {
                            YouTube
                                .library(PODCAST_LIBRARY_BROWSE_ID)
                                .completed()
                        } ?: Result.failure(java.net.SocketTimeoutException("syncSavedPodcasts timed out after ${LIBRARY_SYNC_REMOTE_TIMEOUT_MS}ms")))
                            .getOrThrow()
                            .items
                            .filterIsInstance<PodcastItem>()
                            .distinctBy(PodcastItem::browseId)
                    if (remotePodcasts.isEmpty() && !authoritative) {
                        Timber.w("syncSavedPodcasts: Remote podcasts list is empty, preserving local cache")
                        return@withLock
                    }
                    val remoteIds = remotePodcasts.mapTo(HashSet()) { podcast -> podcast.browseId }
                    val now = LocalDateTime.now()

                    database.withTransaction {
                        if (!libraryActions.isCurrent(refresh)) return@withTransaction
                        val allRemoteSaved = getAllPodcasts().filter { it.remoteSavedAt != null }
                        val stalePodcasts = allRemoteSaved.filter { it.browseId !in remoteIds }
                        val allowRemoval =
                            LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                                localCount = allRemoteSaved.size,
                                remoteCount = remotePodcasts.size,
                                staleCount = stalePodcasts.size,
                                authoritative = authoritative,
                                sessionVerified = sessionVerified,
                            )
                        if (allowRemoval) {
                            stalePodcasts.forEach { podcast ->
                                if (!libraryActions.protects(refresh, podcast.browseId, PLAYLIST, podcast.playlistId)) {
                                    upsert(podcast.copy(remoteSavedAt = null, lastUpdateTime = now))
                                }
                            }
                        } else if (stalePodcasts.isNotEmpty()) {
                            VibraHealthLogger.warn(
                                "LIBRARY_SYNC",
                                "syncSavedPodcasts anti-wipe blocked removal (local=${allRemoteSaved.size}, remote=${remotePodcasts.size}, stale=${stalePodcasts.size})",
                            )
                        }
                        remotePodcasts.forEach { podcast ->
                            if (libraryActions.protects(refresh, podcast.browseId, PLAYLIST, podcast.playlistId)) return@forEach
                            val existing = getPodcast(podcast.browseId)
                            upsert(
                                PodcastEntity(
                                    browseId = podcast.browseId,
                                    playlistId = podcast.playlistId,
                                    title = podcast.title,
                                    authorName = podcast.author?.name,
                                    authorId = podcast.author?.id,
                                    thumbnailUrl = podcast.thumbnail,
                                    localSavedAt = existing?.localSavedAt,
                                    remoteSavedAt = existing?.remoteSavedAt ?: now,
                                    lastUpdateTime = now,
                                ),
                            )
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.e(error, "syncSavedPodcasts: Failed to sync saved podcasts")
                    if (propagateFailures) throw error
                }
            }

        suspend fun syncAutoSyncPlaylists(propagateFailures: Boolean = false) =
            // Vibra: serialize auto-sync playlists with syncSavedPlaylists/syncPlaylistNow via playlistSyncMutex,
            // and keep network fetches outside dbWriteSemaphore (permits are acquired only around Room writes inside syncPlaylist).
            playlistSyncMutex.withLock {
                if (!isLoggedIn()) {
                    if (propagateFailures) throw LibraryLoginRequiredException()
                    Timber.w("Skipping syncAutoSyncPlaylists - user not logged in")
                    return@withLock
                }
                if (!isYtmSyncEnabled()) {
                    if (propagateFailures) throw LibrarySyncDisabledException()
                    Timber.w("Skipping syncAutoSyncPlaylists - sync disabled")
                    return@withLock
                }

                cleanupDuplicatePlaylists()

                val gen = syncGeneration.get()
                val autoSyncPlaylists =
                    try {
                        canonicalPlaylistCopies(
                            database
                                .playlistsByNameAsc()
                                .first()
                                .filter { it.playlist.isAutoSync && it.playlist.browseId != null },
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (propagateFailures) throw e
                        Timber.e(e, "syncAutoSyncPlaylists: Failed to fetch auto-sync playlists")
                        return@withLock
                    }

                Timber.d("syncAutoSyncPlaylists: Found ${autoSyncPlaylists.size} playlists to sync")

                var firstFailure: Exception? = null
                for (playlist in autoSyncPlaylists) {
                    if (!isSyncStillEnabled(gen)) return@withLock
                    val browseId =
                        playlist.playlist.browseId ?: run {
                            Timber.w("syncAutoSyncPlaylists: browseId is null for playlist ${playlist.playlist.name}")
                            continue
                        }
                    try {
                        syncPlaylist(
                            browseId = browseId,
                            playlistId = playlist.playlist.id,
                            propagateFailures = propagateFailures,
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (firstFailure == null) firstFailure = e
                        Timber.e(e, "Failed to sync playlist ${playlist.playlist.name}")
                    }
                }
                if (propagateFailures && firstFailure != null) {
                    throw firstFailure
                }
            }

        suspend fun syncPlaylistNow(
            browseId: String,
            playlistId: String,
            propagateFailures: Boolean = false,
            onProgress: (completedSongs: Int, totalSongs: Int) -> Unit = { _, _ -> },
        ) = playlistSyncMutex.withLock {
            // Vibra: allow explicit/on-demand playlist sync for public remote playlists even when
            // logged out or when background YTM account sync is disabled.
            syncPlaylist(
                browseId = browseId,
                playlistId = playlistId,
                propagateFailures = propagateFailures,
                onProgress = onProgress,
                allowAnonymous = true,
            )
        }

        private suspend fun syncPlaylist(
            browseId: String,
            playlistId: String,
            authoritative: Boolean = false,
            propagateFailures: Boolean = false,
            onProgress: (completedSongs: Int, totalSongs: Int) -> Unit = { _, _ -> },
            allowAnonymous: Boolean = false,
        ) = coroutineScope {
            if (!allowAnonymous && !isYtmSyncEnabled()) {
                Timber.w("syncPlaylist: Skipping - sync disabled")
                return@coroutineScope
            }
            val refresh = libraryActions.refreshSnapshot()
            val gen = syncGeneration.get()
            val normalizedBrowseId =
                app.vibra.library.normalizeRemotePlaylistBrowseId(browseId).ifBlank { browseId }
            // Vibra: gate background sync on active signed-in session, while permitting explicit
            // on-demand fetches of public playlists when signed out or with YTM sync disabled,
            // checking real account identity to prevent session drift when YtmSyncKey == false.
            suspend fun sessionAllowed(): Boolean =
                app.vibra.library.shouldAllowPlaylistSyncSession(
                    allowAnonymous = allowAnonymous,
                    syncStillEnabled = isSyncStillEnabled(gen),
                    refreshAccount = refresh.account,
                    sessionIsCurrent = libraryActions.isCurrent(refresh),
                    identityIsCurrent = libraryActions.isIdentityCurrent(refresh),
                )
            suspend fun canApply(): Boolean =
                sessionAllowed() &&
                    !libraryActions.protectsPlaylist(refresh, playlistId, normalizedBrowseId) &&
                    app.vibra.library.matchesNormalizedPlaylistBrowseId(
                        database.getPlaylistById(playlistId)?.playlist?.browseId,
                        normalizedBrowseId,
                    )
            if (!canApply()) return@coroutineScope
            Timber.d("syncPlaylist: Starting sync for browseId=$normalizedBrowseId, playlistId=$playlistId")

            val page =
                (withTimeoutOrNull(LIBRARY_SYNC_REMOTE_TIMEOUT_MS) {
                    // Vibra: avoid withRefreshAuth (which disables network retries in InnerTube) when anonymous / sync disabled.
                    if (refresh.account != null) {
                        libraryActions.withRefreshAuth(refresh) { YouTube.playlist(normalizedBrowseId).completed() }
                    } else {
                        YouTube.playlist(normalizedBrowseId).completed()
                    }
                } ?: Result.failure(java.net.SocketTimeoutException("syncPlaylist timed out after ${LIBRARY_SYNC_REMOTE_TIMEOUT_MS}ms")))
                    .getOrElse { e ->
                        if (!propagateFailures) {
                            // Vibra: log non-propagated fetch failures once here; callers with propagateFailures=true log at batch level.
                            VibraHealthLogger.warn(
                                "LIBRARY_SYNC",
                                "syncPlaylist failed for browseId=$normalizedBrowseId (${e.javaClass.simpleName}: ${e.message})",
                            )
                        }
                        Timber.e(e, "syncPlaylist: Failed to fetch playlist from YouTube")
                        if (propagateFailures) {
                            throw e
                        }
                        return@coroutineScope
                    }
            if (!canApply()) return@coroutineScope
            val songs =
                page.songs
                    .orEmpty()
                    .map(SongItem::toMediaMetadata)
            Timber.d("syncPlaylist: Fetched ${songs.size} songs from remote")

            if (songs.isEmpty()) {
                // Vibra: evaluate anti-wipe and clear strictly against remote entries so device-local tracks survive.
                val localRemoteCount =
                    try {
                        val entries = database.playlistEntries(playlistId)
                        val localSongIds = database.playlistLocalSongIds(playlistId).toHashSet()
                        entries.count { it.songId !in localSongIds }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Timber.w("syncPlaylist: Failed to count remote entries for empty check", e)
                        0
                    }
                val allowClear =
                    LibrarySyncAntiWipeGuard.shouldAllowPlaylistReplacement(
                        localTrackCount = localRemoteCount,
                        remoteTrackCount = 0,
                        authoritative = authoritative,
                        sessionVerified = authoritative,
                    )
                if (allowClear && localRemoteCount > 0) {
                    dbWriteSemaphore.withPermit {
                        database.withTransaction {
                            if (!canApply()) return@withTransaction
                            clearRemotePlaylistOnEmptyInTx(dao = this, playlistId = playlistId)
                        }
                    }
                } else if (!allowClear && localRemoteCount > 0) {
                    VibraHealthLogger.warn(
                        "LIBRARY_SYNC",
                        "syncPlaylist anti-wipe blocked empty clear for $playlistId (localRemote=$localRemoteCount, authoritative=$authoritative)",
                    )
                }
                Timber.w("syncPlaylist: Remote playlist is empty, skipping sync")
                return@coroutineScope
            }

            val remoteIds = songs.mapNotNull { it.id }
            if (remoteIds.isEmpty()) {
                Timber.w("syncPlaylist: No valid song IDs found, skipping sync")
                return@coroutineScope
            }

            val downloadSnapshot = downloadUtil.playlistDownloadSnapshot(playlistId)
            // Vibra: exclude device-local tracks (isLocal == true) when comparing against remote YouTube IDs.
            val localRemoteIds =
                try {
                    val currentEntries = database.playlistEntries(playlistId)
                    val localSongIds = database.playlistLocalSongIds(playlistId).toHashSet()
                    currentEntries
                        .sortedWith(compareBy<PlaylistSongMap>({ it.position }, { it.id }))
                        .filterNot { it.songId in localSongIds }
                        .map { it.songId }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Timber.w("syncPlaylist: Failed to fetch local songs", e)
                    emptyList()
                }

            if (remoteIds == localRemoteIds) {
                val syncedInPlace =
                    dbWriteSemaphore.withPermit {
                        database.withTransaction {
                            if (!canApply()) return@withTransaction false
                            updateInSyncRemotePlaylistInTx(
                                dao = this,
                                playlistId = playlistId,
                                remoteSongs = songs,
                            )
                        }
                    }
                if (syncedInPlace) {
                    Timber.d("syncPlaylist: Local and remote are in sync, no changes needed")
                    // Vibra: mark any pending LOCAL_CONTENTS mutation completed when local already matches remote.
                    libraryActions.markPlaylistContentsCompleted(playlistId = playlistId, browseId = browseId)
                    onProgress(remoteIds.size, remoteIds.size)
                }
                return@coroutineScope
            }

            Timber.d("syncPlaylist: Updating local playlist (remote: ${remoteIds.size}, localRemote: ${localRemoteIds.size})")

            try {
                onProgress(0, remoteIds.size)
                val outcome =
                    // Vibra: acquire dbWriteSemaphore strictly around the Room write transaction, never during the remote fetch.
                    dbWriteSemaphore.withPermit {
                        database.withTransaction {
                            if (!canApply()) return@withTransaction RemotePlaylistSyncOutcome(applied = false, enqueuedMoves = false)
                            val result =
                                applyRemotePlaylistSyncInTx(
                                    dao = this,
                                    playlistId = playlistId,
                                    browseId = browseId,
                                    remoteSongs = songs,
                                    authoritative = authoritative,
                                    account = refresh.account,
                                    onProgress = onProgress,
                                    onAntiWipeBlocked = { localRemoteCount, remoteCount ->
                                        VibraHealthLogger.warn(
                                            "LIBRARY_SYNC",
                                            "syncPlaylist anti-wipe blocked suspicious truncation for $playlistId (localRemote=$localRemoteCount, remote=$remoteCount)",
                                        )
                                    },
                                )
                            if (result.applied) {
                                // Vibra: allow anonymous/sync-off on-demand sync to commit when sessionAllowed() holds.
                                check(sessionAllowed())
                            }
                            result
                        }
                    }
                if (outcome.enqueuedMoves) libraryActions.requestSync()
                if (outcome.applied) {
                    // Vibra: clear any pending LOCAL_CONTENTS mutation once full sync succeeds so isRefreshing settles.
                    libraryActions.markPlaylistContentsCompleted(playlistId = playlistId, browseId = browseId)
                    downloadUtil.downloadPlaylistAdditions(downloadSnapshot, remoteIds)
                }
                Timber.d("syncPlaylist: Successfully synced playlist")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.e(e, "syncPlaylist: Error during database transaction")
                if (propagateFailures) {
                    throw e
                }
            }
        }
    }

// Vibra: pure helpers and transaction primitives preserving device-local tracks (isLocal == true) during YTM playlist sync.
internal sealed interface MergedPlaylistItem {
    data class LocalEntry(val entry: PlaylistSongMap) : MergedPlaylistItem

    data class RemoteSong(val song: MediaMetadata, val remoteIndex: Int) : MergedPlaylistItem
}

internal data class RemotePlaylistSyncOutcome(
    val applied: Boolean,
    val enqueuedMoves: Boolean,
)

internal fun mergePreservedLocalEntries(
    existingEntries: List<PlaylistSongMap>,
    localSongIds: Set<String>,
    reconciledRemoteSongs: List<MediaMetadata>,
): List<MergedPlaylistItem> {
    if (localSongIds.isEmpty() || existingEntries.isEmpty()) {
        return reconciledRemoteSongs.mapIndexed { idx, song ->
            MergedPlaylistItem.RemoteSong(song = song, remoteIndex = idx)
        }
    }

    val sortedEntries = existingEntries.sortedWith(compareBy<PlaylistSongMap>({ it.position }, { it.id }))
    val matchedRemoteIndexByEntryPos = IntArray(sortedEntries.size) { -1 }
    val remoteUsed = BooleanArray(reconciledRemoteSongs.size)

    // Pass 1: exact match by non-blank setVideoId (distinguishes duplicate remote tracks cleanly).
    val remoteIndicesBySetId = HashMap<String, ArrayDeque<Int>>()
    reconciledRemoteSongs.forEachIndexed { remoteIdx, song ->
        val setId = song.setVideoId?.takeIf(String::isNotBlank) ?: return@forEachIndexed
        remoteIndicesBySetId.getOrPut(setId) { ArrayDeque() }.addLast(remoteIdx)
    }
    sortedEntries.forEachIndexed { entryIdx, entry ->
        if (entry.songId in localSongIds) return@forEachIndexed
        val setId = entry.setVideoId?.takeIf(String::isNotBlank) ?: return@forEachIndexed
        val remoteIdx = remoteIndicesBySetId[setId]?.removeFirstOrNull() ?: return@forEachIndexed
        matchedRemoteIndexByEntryPos[entryIdx] = remoteIdx
        remoteUsed[remoteIdx] = true
    }

    // Pass 2: fallback match by songId for remote entries without setVideoId or with rotated setVideoId.
    val remainingRemoteIndicesBySongId = HashMap<String, ArrayDeque<Int>>()
    reconciledRemoteSongs.forEachIndexed { remoteIdx, song ->
        if (!remoteUsed[remoteIdx]) {
            remainingRemoteIndicesBySongId.getOrPut(song.id) { ArrayDeque() }.addLast(remoteIdx)
        }
    }
    sortedEntries.forEachIndexed { entryIdx, entry ->
        if (entry.songId in localSongIds || matchedRemoteIndexByEntryPos[entryIdx] >= 0) return@forEachIndexed
        val remoteIdx = remainingRemoteIndicesBySongId[entry.songId]?.removeFirstOrNull() ?: return@forEachIndexed
        matchedRemoteIndexByEntryPos[entryIdx] = remoteIdx
        remoteUsed[remoteIdx] = true
    }

    val leadingLocals = mutableListOf<PlaylistSongMap>()
    val localsAfterRemote = Array(reconciledRemoteSongs.size) { mutableListOf<PlaylistSongMap>() }
    var lastSurvivingRemoteIdx = -1

    sortedEntries.forEachIndexed { entryIdx, entry ->
        if (entry.songId in localSongIds) {
            if (lastSurvivingRemoteIdx < 0) {
                leadingLocals += entry
            } else {
                localsAfterRemote[lastSurvivingRemoteIdx] += entry
            }
        } else {
            val matchedIdx = matchedRemoteIndexByEntryPos[entryIdx]
            if (matchedIdx >= 0) {
                lastSurvivingRemoteIdx = matchedIdx
            }
        }
    }

    val merged = ArrayList<MergedPlaylistItem>(leadingLocals.size + reconciledRemoteSongs.size + sortedEntries.size)
    leadingLocals.forEach { merged += MergedPlaylistItem.LocalEntry(it) }
    reconciledRemoteSongs.forEachIndexed { remoteIdx, song ->
        merged += MergedPlaylistItem.RemoteSong(song = song, remoteIndex = remoteIdx)
        localsAfterRemote[remoteIdx].forEach { merged += MergedPlaylistItem.LocalEntry(it) }
    }
    return merged
}

internal suspend fun clearRemotePlaylistOnEmptyInTx(
    dao: DatabaseDao,
    playlistId: String,
) {
    dao.clearRemotePlaylistEntries(playlistId)
    val remainingLocal =
        dao.playlistEntries(playlistId)
            .sortedWith(compareBy<PlaylistSongMap>({ it.position }, { it.id }))
    remainingLocal.forEachIndexed { idx, entry ->
        if (entry.position != idx) {
            dao.update(entry.copy(position = idx))
        }
    }
}

internal suspend fun updateInSyncRemotePlaylistInTx(
    dao: DatabaseDao,
    playlistId: String,
    remoteSongs: List<MediaMetadata>,
): Boolean {
    val localSongIds = dao.playlistLocalSongIds(playlistId).toHashSet()
    val remoteEntries =
        dao.playlistEntries(playlistId)
            .sortedWith(compareBy<PlaylistSongMap>({ it.position }, { it.id }))
            .filterNot { it.songId in localSongIds }
    val remoteIds = remoteSongs.map { it.id }
    if (remoteEntries.map { it.songId } != remoteIds) return false
    remoteEntries.zip(remoteSongs).forEach { (entry, song) ->
        val setId = song.setVideoId
        if (setId != null && setId != entry.setVideoId) {
            dao.update(entry.copy(setVideoId = setId))
        }
    }
    remoteSongs.forEach { song ->
        val existingSong = dao.getSongByIdBlocking(song.id)
        if (existingSong == null) {
            dao.insert(song)
        } else {
            dao.update(existingSong, song)
        }
    }
    return true
}

internal suspend fun applyRemotePlaylistSyncInTx(
    dao: DatabaseDao,
    playlistId: String,
    browseId: String,
    remoteSongs: List<MediaMetadata>,
    authoritative: Boolean,
    account: String?,
    onProgress: (completedSongs: Int, totalSongs: Int) -> Unit = { _, _ -> },
    onAntiWipeBlocked: (localRemoteCount: Int, remoteCount: Int) -> Unit = { _, _ -> },
): RemotePlaylistSyncOutcome {
    val playlistEntity = dao.getPlaylistById(playlistId)?.playlist ?: return RemotePlaylistSyncOutcome(false, false)
    val allEntries =
        dao.playlistEntries(playlistId)
            .sortedWith(compareBy<PlaylistSongMap>({ it.position }, { it.id }))
    val localSongIds = dao.playlistLocalSongIds(playlistId).toHashSet()
    val remoteEntries = allEntries.filterNot { it.songId in localSongIds }
    val effectiveRemoteSongs = remoteSongs.filterNot { it.id in localSongIds }

    val allowReplacement =
        LibrarySyncAntiWipeGuard.shouldAllowPlaylistReplacement(
            localTrackCount = remoteEntries.size,
            remoteTrackCount = effectiveRemoteSongs.size,
            authoritative = authoritative,
            sessionVerified = authoritative,
        )
    if (!allowReplacement) {
        onAntiWipeBlocked(remoteEntries.size, effectiveRemoteSongs.size)
        return RemotePlaylistSyncOutcome(false, false)
    }

    val reconciled = reconcileRemotePlaylistOrder(playlistEntity.isEditable, remoteEntries, effectiveRemoteSongs)
    val orderedSongs = reconciled.orderedSongs
    val mergedItems =
        mergePreservedLocalEntries(
            existingEntries = allEntries,
            localSongIds = localSongIds,
            reconciledRemoteSongs = orderedSongs,
        )

    // Vibra: delete only remote entries so device-local PlaylistSongMap rows keep their IDs and are never duplicated.
    dao.clearRemotePlaylistEntries(playlistId)
    val remoteInsertedIds = IntArray(orderedSongs.size)
    var completedSongs = 0
    mergedItems.forEachIndexed { idx, item ->
        when (item) {
            is MergedPlaylistItem.LocalEntry -> {
                if (item.entry.position != idx) {
                    dao.update(item.entry.copy(position = idx))
                }
            }

            is MergedPlaylistItem.RemoteSong -> {
                val song = item.song
                val songId = song.id
                val existingSong = dao.getSongByIdBlocking(songId)
                if (existingSong == null) {
                    dao.insert(song)
                } else {
                    dao.update(existingSong, song)
                }
                remoteInsertedIds[item.remoteIndex] =
                    dao.insertPlaylistEntry(
                        PlaylistSongMap(
                            songId = songId,
                            playlistId = playlistId,
                            position = idx,
                            setVideoId = song.setVideoId,
                        ),
                    ).toInt()
                completedSongs += 1
                onProgress(completedSongs, orderedSongs.size)
            }
        }
    }

    var enqueuedMoves = false
    val anchorIdx = reconciled.anchorIndex
    if (account != null && anchorIdx != null && reconciled.promotedIndices.isNotEmpty()) {
        val anchorSetId = orderedSongs[anchorIdx].setVideoId
        val anchorEntryId = remoteInsertedIds[anchorIdx]
        if (anchorSetId != null) {
            val remoteId = browseId.removePrefix("VL")
            reconciled.promotedIndices.forEach { promotedIdx ->
                val promotedSong = orderedSongs[promotedIdx]
                val promotedSetId = promotedSong.setVideoId ?: return@forEach
                dao.enqueuePlaylistEdit(
                    PlaylistEdit(
                        account = account,
                        playlistId = playlistId,
                        kind = MOVE,
                        remoteId = remoteId,
                        videoId = promotedSong.id,
                        entryId = remoteInsertedIds[promotedIdx],
                        setId = promotedSetId,
                        afterId = anchorEntryId,
                        afterSetId = anchorSetId,
                        toEnd = false,
                    ),
                )
                enqueuedMoves = true
            }
        }
    }

    return RemotePlaylistSyncOutcome(applied = true, enqueuedMoves = enqueuedMoves)
}

internal data class ReconciledRemotePlaylist(
    val orderedSongs: List<MediaMetadata>,
    val promotedIndices: List<Int>,
    val anchorIndex: Int?,
)

internal fun reconcileRemotePlaylistOrder(
    isEditable: Boolean,
    localEntries: List<PlaylistSongMap>,
    remoteSongs: List<MediaMetadata>,
): ReconciledRemotePlaylist {
    if (!isEditable || localEntries.isEmpty() || remoteSongs.size <= 1) {
        return ReconciledRemotePlaylist(remoteSongs, emptyList(), null)
    }

    val knownSetIds = localEntries.mapNotNullTo(mutableSetOf()) { it.setVideoId }
    val unboundCounts = mutableMapOf<String, Int>()
    val allLocalCounts = mutableMapOf<String, Int>()
    localEntries.forEach { entry ->
        allLocalCounts[entry.songId] = (allLocalCounts[entry.songId] ?: 0) + 1
        if (entry.setVideoId == null) {
            unboundCounts[entry.songId] = (unboundCounts[entry.songId] ?: 0) + 1
        }
    }

    val isExisting = BooleanArray(remoteSongs.size)
    remoteSongs.forEachIndexed { idx, song ->
        val setId = song.setVideoId
        if (setId != null && setId in knownSetIds) {
            isExisting[idx] = true
            val remaining = allLocalCounts[song.id] ?: 0
            if (remaining > 0) allLocalCounts[song.id] = remaining - 1
        }
    }
    remoteSongs.forEachIndexed { idx, song ->
        if (isExisting[idx]) return@forEachIndexed
        val counts = if (song.setVideoId == null) allLocalCounts else unboundCounts
        val remaining = counts[song.id] ?: 0
        if (remaining > 0) {
            counts[song.id] = remaining - 1
            isExisting[idx] = true
        }
    }

    val firstExistingIndex = isExisting.indexOfFirst { it }
    if (firstExistingIndex < 0) {
        return ReconciledRemotePlaylist(remoteSongs, emptyList(), null)
    }

    val trailingNew = mutableListOf<MediaMetadata>()
    val remaining = mutableListOf<MediaMetadata>()
    remoteSongs.forEachIndexed { idx, song ->
        if (!isExisting[idx] && idx > firstExistingIndex) {
            trailingNew += song
        } else {
            remaining += song
        }
    }

    if (trailingNew.isEmpty()) {
        return ReconciledRemotePlaylist(remoteSongs, emptyList(), null)
    }

    val promoted = trailingNew.asReversed()
    val ordered = promoted + remaining
    return ReconciledRemotePlaylist(
        orderedSongs = ordered,
        promotedIndices = promoted.indices.toList(),
        anchorIndex = promoted.size,
    )
}

internal fun reconcileLikedSongTimestamps(
    songIds: List<String>,
    existingLikedDates: Map<String, LocalDateTime>,
    fallbackTimestamp: LocalDateTime,
): List<LocalDateTime> {
    if (songIds.isEmpty()) return emptyList()

    val timestamps = songIds.map { songId -> existingLikedDates[songId] }.toMutableList()
    var index = 0
    while (index < timestamps.size) {
        if (timestamps[index] != null) {
            index += 1
            continue
        }

        val runStart = index
        while (index < timestamps.size && timestamps[index] == null) {
            index += 1
        }
        val runEnd = index
        val previousTimestamp = timestamps.getOrNull(runStart - 1)
        val nextTimestamp = timestamps.getOrNull(runEnd)

        for (runIndex in runStart until runEnd) {
            timestamps[runIndex] =
                if (previousTimestamp != null) {
                    previousTimestamp.minusNanos(
                        (runIndex - runStart + 1).toLong() * LIKED_SONG_ORDER_STEP_NANOS,
                    )
                } else if (nextTimestamp != null) {
                    nextTimestamp.plusNanos(
                        (runEnd - runIndex).toLong() * LIKED_SONG_ORDER_STEP_NANOS,
                    )
                } else {
                    fallbackTimestamp.minusNanos(runIndex.toLong() * LIKED_SONG_ORDER_STEP_NANOS)
                }
        }
    }

    return timestamps.map { timestamp ->
        checkNotNull(timestamp)
    }
}
