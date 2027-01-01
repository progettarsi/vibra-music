/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.datastore.preferences.core.Preferences
import androidx.room.Entity
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.constants.YtmSyncKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.utils.toPlaybackAuthState
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Entity(tableName = "library_mutation", primaryKeys = ["account", "target", "targetId"])
data class LibraryMutation(
    val account: String,
    val target: String,
    val targetId: String,
    val localId: String,
    val desired: Boolean,
    val revision: String,
    val createdAt: Long,
    val completedAt: Long? = null,
    val rejected: Boolean = false,
    val nextAttemptAt: Long? = null,
)

private const val LOCAL_CONTENTS = ""
private const val CONTENTS = "contents"
private const val ALBUM_CONTENTS = "album_contents"
internal const val VIDEO = "video"
internal const val PLAYLIST = "playlist"
internal const val CHANNEL = "channel"
private const val PROPAGATION_MILLIS = 5 * 60 * 1_000L
private const val COMPLETED_RETENTION_MILLIS = 24 * 60 * 60 * 1_000L
private const val IMMEDIATE_CONTENTS_RETRY_BACKOFF_MILLIS = 15_000L

internal class LibraryRefresh(
    val account: String?,
    val startedAt: Long,
    val auth: PlaybackAuthState,
    val identity: String? = account,
)

@Singleton
class LibraryActions internal constructor(
    private val database: MusicDatabase,
    private val preferences: Flow<Preferences>,
    private val now: () -> Long = System::currentTimeMillis,
    private val coverDirectory: File? = null,
    private val scheduleRetry: (Long) -> Unit = {},
    private val isNetworkAvailable: () -> Boolean = { false },
    private val enqueueWork: () -> Unit,
) {
    @Inject
    constructor(@ApplicationContext context: Context, database: MusicDatabase) : this(
        database,
        context.dataStore.data,
        coverDirectory = File(context.filesDir, "playlist-sync-covers"),
        scheduleRetry = { scheduleLibraryWakeup(context, it) },
        isNetworkAvailable = { hasActiveInternet(context) },
        enqueueWork = { scheduleLibraryWork(context) },
    )

    /** Told when a song's like is switched on or off; the personalization engine listens here. */
    @Volatile
    var onLikeChanged: ((songId: String, liked: Boolean) -> Unit)? = null

    /** Atomic in-transaction bilateral Spotify outbox hook (registered by SpotifySyncRepository). */
    @Volatile
    var spotifyHook: app.vibra.spotify.SpotifyMutationHook? = null

    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO + app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("LibraryActions"),
        )
    private val drainMutex = Mutex()
    private val pendingContinuations = ConcurrentHashMap<String, String>()
    private val playlistOutbox = PlaylistOutbox(
        database, now, { coverFile(it).takeIf(File::isFile)?.readBytes() ?: throw PlaylistEditConflict() }, { coverFile(it).delete() },
    )
    private val workRequests = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (ignored in workRequests) {
                delay(100)
                workRequests.tryReceive()
                localResult { enqueueWork() }
                    .onFailure { Timber.w("Could not schedule library sync (%s)", it.javaClass.simpleName) }
            }
        }
    }

    fun start(context: Context? = null) {
        context?.applicationContext?.let { appContext ->
            scope.launch(Dispatchers.IO) {
                app.vibra.startup.StartupWork.optional("library_recovery_schedule") {
                    scheduleLibraryRecovery(appContext)
                }
            }
        }
        scope.launch {
            preferences
                .map { it.syncAccount() }
                .distinctUntilChanged()
                .collect { account ->
                    if (database.pendingLibraryMutations(LOCAL_CONTENTS).isNotEmpty() ||
                        account != null && (database.pendingLibraryMutations(account).isNotEmpty() ||
                            database.pendingPlaylistEdits(account).any { !it.blocked })
                    ) schedule()
                }
        }
    }

    fun toggleAlbum(
        album: AlbumEntity,
        insertIfMissing: Boolean = false,
        suppressSpotifyHook: Boolean = false,
    ): Job = submit {
        // Guardrail: hybrid albums stay cached in hybrid_album_cache and are not saved as AlbumEntity yet.
        if (app.vibra.hybrid.HybridIds.isHybridAlbumId(album.id)) return@submit
        mutate {
            val stored = libraryAlbumEntity(album.id)
            val current = stored ?: album.takeIf { insertIfMissing } ?: return@mutate
            val next = current.localToggleLike()
            if (stored == null) insert(next) else update(next)
            if (!current.isLocal) {
                enqueue(PLAYLIST, current.playlistId, current.id, next.bookmarkedAt != null)
                if (current.songCount == 0 && next.bookmarkedAt != null) {
                    enqueue(ALBUM_CONTENTS, current.id, current.id, true, account = LOCAL_CONTENTS)
                }
                if (!suppressSpotifyHook) {
                    spotifyQueued = spotifyQueued || (spotifyHook?.onAlbumSavedChangedInTx(database, current.id, next.bookmarkedAt != null) == true)
                }
            }
        }
    }

    fun toggleAlbum(album: AlbumItem): Job = toggleAlbum(
        AlbumEntity(
            id = album.id,
            playlistId = album.playlistId,
            title = album.title,
            year = album.year,
            thumbnailUrl = album.thumbnail,
            songCount = 0,
            duration = 0,
            explicit = album.explicit,
        ),
        insertIfMissing = true,
    )

    fun toggleArtist(
        artist: ArtistEntity,
        suppressSpotifyHook: Boolean = false,
    ): Job = submit {
        mutate {
            val stored = getArtistById(artist.id)
            val current = stored ?: artist
            val next = current.localToggleLike()
            if (stored == null) insert(next) else update(next)
            if (!current.isLocal) {
                enqueue(CHANNEL, current.channelId ?: current.id, current.id, next.bookmarkedAt != null)
                if (!suppressSpotifyHook) {
                    spotifyQueued = spotifyQueued || (spotifyHook?.onArtistFollowedChangedInTx(database, current.id, next.bookmarkedAt != null) == true)
                }
            }
        }
    }

    /** Idempotent follow for onboarding/imports: routes DB + YTM + Spotify through LibraryActions. */
    suspend fun followArtists(
        artists: List<ArtistEntity>,
        suppressSpotifyHook: Boolean = false,
    ): Result<Unit> = localResult {
        mutate {
            artists.distinctBy { it.id }.forEach { incoming ->
                val stored = getArtistById(incoming.id)
                val current = stored ?: incoming
                if (current.bookmarkedAt == null) {
                    val followed = current.copy(bookmarkedAt = LocalDateTime.now())
                    if (stored == null) insert(followed) else update(followed)
                    if (!followed.isLocal) {
                        enqueue(CHANNEL, followed.channelId ?: followed.id, followed.id, true)
                        if (!suppressSpotifyHook) {
                            spotifyQueued = spotifyQueued || (spotifyHook?.onArtistFollowedChangedInTx(database, followed.id, true) == true)
                        }
                    }
                }
            }
        }
    }

    suspend fun removePlaylists(ids: List<String>): Result<Unit> = localResult {
        mutate {
            ids.distinct().forEach { id ->
                val current = getPlaylistById(id)?.playlist ?: return@forEach
                if (!current.isEditable) {
                    if (!current.isLocal && current.bookmarkedAt != null) {
                        enqueue(PLAYLIST, current.browseId, current.id, false)
                    }
                } else {
                    val edit = playlistEditFor(current, DELETE)
                    if (edit != null) {
                        val pending = playlistEdits(id)
                        val creation = pending.firstOrNull { it.kind == CREATE }
                        pending.filter { it.kind != CREATE }.forEach { deletePlaylistEdit(it.id) }
                        if (creation != null && creation.attempt == null) {
                            deletePlaylistEdit(creation.id)
                        } else {
                            enqueueEdit(edit)
                        }
                    }
                }
                clearPendingPlaylistContentsInTx(
                    dao = this,
                    playlistId = current.id,
                    browseId = current.browseId,
                    pendingContinuations = pendingContinuations,
                    completedAt = now(),
                )
                spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistRemovedInTx(database, current.id) == true)
                delete(current)
            }
        }
    }

    suspend fun createPlaylist(name: String, publish: Boolean): Result<String> = localResult {
        mutate {
            val entity = PlaylistEntity(name = name, bookmarkedAt = LocalDateTime.now())
            insert(entity)
            if (publish) {
                if (account != null && syncEnabled) queuePublication(entity)
                spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistCreatedInTx(database, entity.id, name, publish = true) == true)
            }
            entity.id
        }
    }

    suspend fun publishPlaylist(id: String): Result<Unit> = localResult {
        mutate {
            val current = requireNotNull(getPlaylistById(id)).playlist
            if (account != null && syncEnabled && current.browseId == null && playlistEdits(id).none { it.kind == CREATE }) {
                queuePublication(current)
            }
            spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistCreatedInTx(database, current.id, current.name, publish = true) == true)
        }
    }

    suspend fun renamePlaylist(id: String, name: String): Result<Unit> = localResult {
        mutate {
            val playlist = requireNotNull(getPlaylistById(id)).playlist
            check(playlist.isEditable)
            if (playlist.name != name) {
                playlistEditFor(playlist, RENAME)?.let {
                    val pendingRename = playlistEdits(id).firstOrNull { old -> old.kind == RENAME }
                    if (pendingRename == null) {
                        enqueueEdit(it.copy(value = name))
                    } else {
                        updatePlaylistEdit(pendingRename.copy(value = name, nextAttemptAt = null, blocked = false))
                        queued = true
                    }
                }
                spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistRenamedInTx(database, playlist.id, name) == true)
                update(playlist.copy(name = name, lastUpdateTime = LocalDateTime.now()))
            }
        }
    }

    suspend fun addPlaylistSongs(
        id: String,
        songIds: List<String>,
        metadata: List<MediaMetadata> = emptyList(),
        allowDuplicates: Boolean = false,
        suppressSpotifyHook: Boolean = false,
        prependToTop: Boolean = true,
        adoptIfReadOnly: Boolean = false,
    ): Result<List<String>> = localResult {
        mutate {
            val stored = requireNotNull(getPlaylistById(id)).playlist
            if (!adoptIfReadOnly) {
                check(stored.isEditable)
            }
            val existing = playlistEntries(id)
            val present = existing.mapTo(mutableSetOf()) { it.songId }
            // Guardrail: never persist unresolved `hybridtrk:` IDs inside local playlists.
            val safeSongIds = songIds.filterNot { app.vibra.hybrid.HybridIds.isAnyHybridId(it) }
            val songs = if (allowDuplicates) safeSongIds else safeSongIds.filter { present.add(it) }
            if (songs.isEmpty()) return@mutate emptyList()
            val wasAdopted = !stored.isEditable && adoptIfReadOnly
            val playlist =
                if (wasAdopted) {
                    adoptReadOnlyPlaylistAsLocalInTx(
                        dao = this,
                        playlist = stored,
                        nowTime = LocalDateTime.now(),
                        completedAt = now(),
                        pendingContinuations = pendingContinuations,
                        enqueuePlaylistUnbookmark = { remoteId, localId ->
                            enqueue(PLAYLIST, remoteId, localId, false)
                        },
                    )
                } else {
                    stored
                }
            val effectiveExisting = if (wasAdopted) playlistEntries(id) else existing
            val edit = playlistEditFor(playlist, ADD)
            val uniqueIds = songs.toSet()
            val origins = loadSongOrigins(uniqueIds)
            if (origins.size != uniqueIds.size) {
                val metadataById = metadata.associateBy { it.id }
                val missing = uniqueIds.filterNot(origins::containsKey)
                missing.forEach { songId -> insert(requireNotNull(metadataById[songId])) }
                // Read back persisted flags in case an insert was ignored or the metadata was local.
                if (edit != null) origins.putAll(loadSongOrigins(missing))
            }
            val firstExisting = effectiveExisting.firstOrNull()
            val moveEdit = if (prependToTop && edit != null && firstExisting != null) edit.copy(kind = MOVE) else null
            if (prependToTop && effectiveExisting.isNotEmpty()) {
                if (effectiveExisting.indices.all { effectiveExisting[it].position == it }) {
                    shiftPlaylistEntries(id, songs.size)
                } else {
                    // Older backups may contain gaps or repeated positions. Retain the repair path.
                    effectiveExisting.forEachIndexed { index, entry ->
                        val shifted = index + songs.size
                        if (entry.position != shifted) update(entry.copy(position = shifted))
                    }
                }
            }
            val start = if (prependToTop) 0 else (effectiveExisting.maxOfOrNull { it.position } ?: -1) + 1
            val entries = songs.mapIndexed { index, songId ->
                PlaylistSongMap(playlistId = id, songId = songId, position = start + index)
            }
            val ids = insertPlaylistEntries(entries)
            if (edit != null) entries.forEachIndexed { index, map ->
                val isLocalSong = origins[map.songId] == true
                val entry = map.copy(id = ids[index].toInt())
                // Vibra: never crash when adding a device-local song to a fused playlist; only enqueue YTM for remote tracks.
                if (!isLocalSong) {
                    enqueueEdit(itEditFor(edit, entry, allowDuplicates))
                    moveEdit?.let { move ->
                        enqueueEdit(
                            move.forEntry(entry).copy(
                                afterId = firstExisting!!.id,
                                afterSetId = firstExisting.setVideoId,
                                toEnd = false,
                            ),
                        )
                    }
                }
            }
            update(playlist.copy(lastUpdateTime = LocalDateTime.now()))
            if (!suppressSpotifyHook) {
                spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistSongsAddedInTx(database, playlist.id, songs) == true)
            }
            songs
        }
    }

    private fun itEditFor(edit: PlaylistEdit, map: PlaylistSongMap, allowDuplicates: Boolean): PlaylistEdit =
        edit.forEntry(map).copy(value = "duplicate".takeIf { allowDuplicates })

    suspend fun removePlaylistSongs(
        id: String,
        songIds: Set<String> = emptySet(),
        entryIds: Set<Int> = emptySet(),
        suppressSpotifyHook: Boolean = false,
    ): Result<Unit> = localResult {
        mutate {
            val playlist = requireNotNull(getPlaylistById(id)).playlist
            check(playlist.isEditable)
            val edit = playlistEditFor(playlist, REMOVE)
            val entries = playlistEntries(id)
            val (removed, kept) = entries.partition { it.id in entryIds || it.songId in songIds }
            val remoteRemovedSongIds = mutableListOf<String>()
            val origins = loadSongOrigins(removed.mapTo(HashSet()) { it.songId })
            removed.forEach { entry ->
                val isLocalSong = entry.songId.isLocalMediaId() || origins[entry.songId] == true
                // Vibra: never enqueue YouTube Music or Spotify remote edits for device-local tracks.
                if (!isLocalSong) {
                    edit?.let { enqueueEdit(it.forEntry(entry)) }
                    remoteRemovedSongIds += entry.songId
                }
                delete(entry)
            }
            kept.forEachIndexed { index, entry -> if (entry.position != index) update(entry.copy(position = index)) }
            if (removed.isNotEmpty()) {
                update(playlist.copy(lastUpdateTime = LocalDateTime.now()))
                if (!suppressSpotifyHook && remoteRemovedSongIds.isNotEmpty()) {
                    spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistSongsRemovedInTx(database, playlist.id, remoteRemovedSongIds) == true)
                }
            }
        }
    }

    suspend fun movePlaylistSong(id: String, entryId: Int, beforeId: Int?, afterId: Int?, toEnd: Boolean): Result<Unit> =
        localResult {
            mutate {
                val playlist = requireNotNull(getPlaylistById(id)).playlist
                check(playlist.isEditable)
                val entries = playlistEntries(id).toMutableList()
                val entry = entries.firstOrNull { it.id == entryId } ?: return@mutate
                entries.remove(entry)
                val before = entries.firstOrNull { it.id == beforeId }
                val after = entries.firstOrNull { it.id == afterId }
                val index = when {
                    toEnd -> entries.size
                    after != null -> entries.indexOf(after)
                    before != null -> entries.indexOf(before) + 1
                    else -> return@mutate
                }
                entries.add(index, entry)
                entries.forEachIndexed { position, item -> if (item.position != position) update(item.copy(position = position)) }
                val isLocalSong =
                    entry.songId.isLocalMediaId() || isStoredLocalSong(entry.songId) == true
                // Vibra: keep device-local reordering local-only; for remote tracks anchor against nearest remote neighbor.
                if (!isLocalSong) {
                    var remoteBefore: PlaylistSongMap? = null
                    for (pos in (index - 1) downTo 0) {
                        val candidate = entries[pos]
                        if (!candidate.songId.isLocalMediaId() && isStoredLocalSong(candidate.songId) != true) {
                            remoteBefore = candidate
                            break
                        }
                    }
                    var remoteAfter: PlaylistSongMap? = null
                    for (pos in (index + 1) until entries.size) {
                        val candidate = entries[pos]
                        if (!candidate.songId.isLocalMediaId() && isStoredLocalSong(candidate.songId) != true) {
                            remoteAfter = candidate
                            break
                        }
                    }
                    val remoteToEnd = remoteAfter == null
                    playlistEditFor(playlist, MOVE)?.let {
                        enqueueEdit(it.forEntry(entry).copy(
                            beforeId = remoteBefore?.id, beforeSetId = remoteBefore?.setVideoId,
                            afterId = remoteAfter?.id, afterSetId = remoteAfter?.setVideoId, toEnd = remoteToEnd,
                        ))
                    }
                    spotifyQueued = spotifyQueued || (
                        spotifyHook?.onPlaylistSongMovedInTx(
                            database = database,
                            playlistId = playlist.id,
                            songId = entry.songId,
                            entryId = entry.id,
                            beforeEntryId = remoteBefore?.id,
                            afterEntryId = remoteAfter?.id,
                            beforeSongId = remoteBefore?.songId,
                            afterSongId = remoteAfter?.songId,
                            toEnd = remoteToEnd,
                        ) == true
                    )
                }
                update(playlist.copy(lastUpdateTime = LocalDateTime.now()))
            }
        }

    suspend fun isPublishedOrPending(id: String): Boolean =
        database.getPlaylistById(id)?.playlist?.browseId != null || database.playlistEdits(id).any { it.kind == CREATE }

    suspend fun changePlaylistCover(id: String, image: ByteArray?): Result<Unit> = localResult {
        val name = image?.let { UUID.randomUUID().toString() }
        val file = name?.let(::coverFile)
        try {
            if (image != null) {
                checkNotNull(file).parentFile?.mkdirs()
                file.writeBytes(image)
            }
            mutate {
                val playlist = requireNotNull(getPlaylistById(id)).playlist
                check(playlist.isEditable)
                // Vibra: allow local & Spotify-only playlists to keep custom covers when YTM is signed out.
                playlistEditFor(playlist, COVER)?.let { edit -> enqueueEdit(edit.copy(value = name)) }
                update(playlist.copy(thumbnailUrl = file?.let { Uri.fromFile(it).toString() }, lastUpdateTime = LocalDateTime.now()))
            }
        } catch (error: Exception) {
            // A cancelled transaction may already have committed. Keep its file available for the worker.
            if (error !is CancellationException) file?.delete()
            throw error
        }
    }

    fun observePlaylistSync(id: String): Flow<PlaylistSyncStatus?> =
        database.observePlaylistEdits(id).map { pending ->
            val edit = pending.firstOrNull() ?: return@map null
            val uncertain = edit.attempt != null && (edit.nextAttemptAt != null || edit.blocked)
            val state = when {
                uncertain && edit.kind == CREATE -> PlaylistSyncState.ConfirmCreation
                uncertain && edit.kind == ADD && !edit.blocked -> PlaylistSyncState.ConfirmAddition
                edit.blocked -> PlaylistSyncState.NeedsAttention
                else -> PlaylistSyncState.Pending
            }
            PlaylistSyncStatus(state, edit.id)
        }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeLibrarySync(): Flow<LibrarySyncState?> =
        preferences.map { it.accountIdentity() }.distinctUntilChanged().flatMapLatest { account ->
            if (account == null) flowOf(null)
            else database.observeLibraryOutboxState(account).map { status ->
                when (status) {
                    1 -> LibrarySyncState.Pending
                    2 -> LibrarySyncState.NeedsAttention
                    3 -> LibrarySyncState.RemovalNeedsAttention
                    else -> null
                }
            }
        }.distinctUntilChanged()

    suspend fun retryRemovedPlaylists(): Result<Unit> = localResult {
        drainMutex.withLock {
            val account = requireNotNull(preferences.first().syncAccount())
            database.retryRemovedPlaylistEdits(account)
            schedule()
        }
    }

    suspend fun retryPlaylist(id: String, confirmedEditId: Long? = null): Result<Unit> = localResult {
        drainMutex.withLock {
            mutate {
                val pending = playlistEdits(id).firstOrNull() ?: return@mutate
                check(pending.account == account && syncEnabled)
                val attempt = if (pending.id == confirmedEditId) pending.confirmAttempt() else pending.attempt
                updatePlaylistEdit(pending.copy(attempt = attempt, nextAttemptAt = null, blocked = false))
                queued = true
            }
        }
    }

    internal suspend fun protectsPlaylist(
        refresh: LibraryRefresh, id: String, remoteId: String? = null,
    ): Boolean = database.protectsPlaylistEdit(id, remoteId?.removePrefix("VL"), protectionSince(refresh))

    internal suspend fun hasPendingPlaylistContents(
        playlistIds: Collection<String>,
        browseId: String,
    ): Boolean {
        val normalizedId = normalizeRemotePlaylistBrowseId(browseId).ifBlank { browseId.trim() }
        val candidateTargets = setOf(normalizedId, "VL$normalizedId")
        val localIds = playlistIds.toSet()
        return database
            .pendingLibraryMutations(LOCAL_CONTENTS)
            .any { it.target == CONTENTS && (it.localId in localIds || it.targetId in candidateTargets) }
    }

    private fun coverFile(name: String): File {
        check(UUID.fromString(name).toString() == name)
        return File(checkNotNull(coverDirectory), name)
    }

    fun observePlaylistContentsPending(playlistId: String): Flow<Boolean> =
        database.observePlaylistContentsPending(playlistId).distinctUntilChanged()

    internal suspend fun markPlaylistContentsCompleted(
        playlistId: String,
        browseId: String,
    ) {
        val normalizedId = normalizeRemotePlaylistBrowseId(browseId).ifBlank { browseId }
        database.withTransaction {
            listOf(normalizedId, browseId, "VL$normalizedId").distinct().forEach { targetId ->
                val pending = libraryMutation(LOCAL_CONTENTS, CONTENTS, targetId)
                if (pending != null && pending.localId == playlistId && pending.completedAt == null) {
                    pendingContinuations.remove(pending.revision)
                    saveLibraryMutation(pending.copy(completedAt = now(), nextAttemptAt = null))
                }
            }
        }
    }

    fun togglePlaylist(playlist: PlaylistEntity): Job = submit {
        mutate {
            val current = getPlaylistById(playlist.id)?.playlist ?: return@mutate
            savePlaylistToggle(current)
        }
    }

    fun togglePlaylist(
        playlist: PlaylistItem,
        songs: List<SongItem>,
        hasMoreSongs: Boolean = false,
        initialContinuation: String? = null,
    ): Job = submit {
        val trimmedContinuation = initialContinuation?.takeIf { it.isNotBlank() }
        mutate {
            toggleRemotePlaylistInTx(
                dao = this,
                playlist = playlist,
                songs = songs,
                hasMoreSongs = hasMoreSongs,
                protectsEdit = { localId, remoteId ->
                    protectsPlaylistEdit(localId, remoteId, now() - PROPAGATION_MILLIS)
                },
                enqueuePlaylistLike = { remoteId, localId, desired ->
                    enqueue(PLAYLIST, remoteId, localId, desired)
                },
                enqueueContents = { remoteId, localId, desired ->
                    val previous =
                        libraryMutation(LOCAL_CONTENTS, CONTENTS, remoteId)
                            ?: libraryMutation(LOCAL_CONTENTS, CONTENTS, "VL$remoteId")
                    previous?.revision?.let(pendingContinuations::remove)
                    val revision = enqueue(CONTENTS, remoteId, localId, desired, account = LOCAL_CONTENTS)
                    if (desired && hasMoreSongs && trimmedContinuation != null && songs.isNotEmpty() && revision != null) {
                        pendingContinuations[revision] = trimmedContinuation
                    }
                },
                onSpotifyBookmarkToggled = { localId, bookmarked ->
                    spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistBookmarkToggledInTx(database, localId, bookmarked) == true)
                },
            )
        }
    }

    private suspend fun Mutation.savePlaylistToggle(current: PlaylistEntity): PlaylistEntity {
        val remoteId = current.browseId?.let(::normalizeRemotePlaylistBrowseId)?.takeIf { it.isNotBlank() }
        val toggled = current.localToggleLike()
        val next =
            if (!current.isLocal && remoteId != null && current.browseId != remoteId) {
                toggled.copy(browseId = remoteId)
            } else {
                toggled
            }
        database.update(next)
        if (!current.isLocal) {
            enqueue(PLAYLIST, remoteId, current.id, next.bookmarkedAt != null)
            val pending =
                remoteId?.let {
                    database.libraryMutation(LOCAL_CONTENTS, CONTENTS, it)
                        ?: database.libraryMutation(LOCAL_CONTENTS, CONTENTS, "VL$it")
                }
            val entriesCount = playlistEntries(current.id).size
            val isIncomplete =
                entriesCount == 0 ||
                    (!next.isEditable && next.remoteSongCount != null && entriesCount < next.remoteSongCount)
            val needsContents =
                (pending != null && pending.completedAt == null) ||
                    (next.bookmarkedAt != null && isIncomplete)
            if (needsContents) {
                pending?.revision?.let(pendingContinuations::remove)
                val targetId = if (next.bookmarkedAt == null && pending != null) pending.targetId else remoteId
                enqueue(CONTENTS, targetId, current.id, next.bookmarkedAt != null, account = LOCAL_CONTENTS)
            }
            spotifyQueued = spotifyQueued || (spotifyHook?.onPlaylistBookmarkToggledInTx(database, current.id, next.bookmarkedAt != null) == true)
        }
        return next
    }

    suspend fun changeSong(
        id: String,
        metadata: MediaMetadata? = null,
        suppressSpotifyHook: Boolean = false,
        transform: (SongEntity) -> SongEntity,
    ): Result<SongEntity> {
        // Guardrail: never persist an unresolved hybrid track ID into Room library/likes.
        if (app.vibra.hybrid.HybridIds.isAnyHybridId(id)) {
            return Result.failure(IllegalArgumentException("Cannot persist unresolved hybrid ID: $id"))
        }
        return localResult {
            mutate {
                val current = getSongById(id)?.song ?: run {
                    val safeMetadata = requireNotNull(metadata).let { meta ->
                        meta.copy(album = meta.album?.takeUnless { app.vibra.hybrid.HybridIds.isHybridAlbumId(it.id) })
                    }
                    insert(safeMetadata)
                    checkNotNull(getSongById(id)?.song)
                }
                val next = transform(current)
                if (current != next) {
                    update(next)
                    if (!current.isLocal) enqueue(VIDEO, id, id, next.liked)
                    if (current.liked != next.liked) {
                        onLikeChanged?.invoke(id, next.liked)
                        if (!current.isLocal && !suppressSpotifyHook) {
                            spotifyQueued = spotifyQueued || (spotifyHook?.onSongLikeChangedInTx(database, id, next.liked) == true)
                        }
                    }
                }
                next
            }
        }
    }

    /**
     * Routes `SongEntity.toggleLibrary()` through LibraryActions so removing a liked song from
     * library also notifies YTM, AlgoEngine, and Spotify outbox atomically (closes direct DB bypasses).
     */
    fun toggleSongLibrary(id: String): Job = submit {
        if (app.vibra.hybrid.HybridIds.isAnyHybridId(id)) return@submit
        mutate {
            val current = getSongById(id)?.song ?: return@mutate
            val next = current.toggleLibrary()
            if (current != next) {
                update(next)
                if (current.liked != next.liked) {
                    if (!current.isLocal) {
                        enqueue(VIDEO, id, id, next.liked)
                        spotifyQueued = spotifyQueued || (spotifyHook?.onSongLikeChangedInTx(database, id, next.liked) == true)
                    }
                    onLikeChanged?.invoke(id, next.liked)
                }
            }
        }
    }

    suspend fun changeSongs(
        ids: Collection<String>,
        transform: (SongEntity) -> SongEntity,
    ): Set<String> = coroutineScope {
        val failedSongIds = linkedSetOf<String>()
        ids.distinct().chunked(8).forEach { batch ->
            batch.map { id ->
                async { id to changeSong(id, transform = transform) }
            }.awaitAll()
                .filter { (_, result) -> result.isFailure }
                .forEach { (id, _) -> failedSongIds += id }
        }
        failedSongIds
    }

    suspend fun setPodcastSaved(id: String, save: Boolean): Result<Unit> = localResult {
        mutate {
            val current = requireNotNull(getPodcast(id))
            val now = LocalDateTime.now()
            upsert(current.copy(
                localSavedAt = if (save) current.localSavedAt ?: now else null,
                remoteSavedAt = if (save) current.remoteSavedAt else null,
                lastUpdateTime = now,
            ))
            enqueue(PLAYLIST, current.playlistId, id, save)
        }
    }

    internal suspend fun refreshSnapshot(): LibraryRefresh {
        val prefs = preferences.first()
        return LibraryRefresh(
            account = prefs.syncAccount(),
            startedAt = now(),
            auth = prefs.toPlaybackAuthState(),
            identity = prefs.accountIdentity(),
        )
    }

    internal suspend fun <T> withRefreshAuth(refresh: LibraryRefresh, fetch: suspend () -> T): T =
        YouTube.withLibraryAuth(refresh.auth, fetch)

    internal suspend fun isCurrent(refresh: LibraryRefresh): Boolean =
        refresh.account != null && refresh.account == preferences.first().syncAccount()

    internal suspend fun isIdentityCurrent(refresh: LibraryRefresh): Boolean =
        refresh.identity == preferences.first().accountIdentity()

    internal suspend fun protects(refresh: LibraryRefresh, localId: String, target: String, targetId: String? = null): Boolean {
        val account = refresh.account ?: return false
        return database.hasProtectedLibraryMutation(account, localId, target, targetId, protectionSince(refresh))
    }

    internal fun protectionSince(refresh: LibraryRefresh): Long =
        minOf(refresh.startedAt, now() - PROPAGATION_MILLIS)

    private fun submit(action: suspend () -> Unit): Job = scope.launch {
        localResult(action).onFailure { Timber.w("Local library action failed (%s)", it.javaClass.simpleName) }
    }

    private inner class Mutation(
        val account: String?,
        val syncEnabled: Boolean = true,
    ) : moe.rukamori.archivetune.db.DatabaseDao by database {
        var queued = false
        var localContentsQueued = false
        var spotifyQueued = false

        // Stay below SQLite's parameter limit even on older devices.
        suspend fun loadSongOrigins(ids: Collection<String>): MutableMap<String, Boolean> {
            val origins = HashMap<String, Boolean>(ids.size)
            ids.chunked(900).forEach { batch ->
                songOrigins(batch).forEach { origins[it.id] = it.isLocal }
            }
            return origins
        }

        suspend fun playlistEditFor(playlist: PlaylistEntity, kind: String): PlaylistEdit? {
            val pending = firstPlaylistEdit(playlist.id)
            val remoteId = playlist.browseId?.removePrefix("VL")
            if (remoteId == null && pending?.kind != CREATE) return null
            val owner = pending?.account ?: playlistEditAccount(playlist.id) ?: account ?: return null
            check(account == null || account == owner)
            return PlaylistEdit(account = owner, playlistId = playlist.id, kind = kind, remoteId = remoteId)
        }

        suspend fun enqueueEdit(edit: PlaylistEdit) {
            enqueuePlaylistEdit(edit)
            queued = true
        }

        suspend fun queuePublication(playlist: PlaylistEntity) {
            val currentAccount = account ?: return
            if (!syncEnabled || !playlist.isEditable) return
            val edit = PlaylistEdit(account = currentAccount, playlistId = playlist.id, kind = CREATE)
            enqueueEdit(edit.copy(value = playlistCreationMarker()))
            enqueueEdit(edit.copy(kind = RENAME, value = playlist.name))
            remotePlaylistEntries(playlist.id).forEach { entry ->
                enqueueEdit(edit.copy(kind = ADD, value = "duplicate").forEntry(entry))
            }
        }

        suspend fun enqueue(
            target: String,
            targetId: String?,
            localId: String,
            desired: Boolean,
            account: String? = this.account,
        ): String? {
            if (account == null || targetId.isNullOrBlank()) return null
            val localOnly = account != LOCAL_CONTENTS && !syncEnabled
            if (localOnly) {
                val previous = libraryMutation(account, target, targetId)
                if (previous == null || previous.completedAt != null) return null
            }
            val revision = UUID.randomUUID().toString()
            saveLibraryMutation(
                LibraryMutation(
                    account = account,
                    target = target,
                    targetId = targetId,
                    localId = localId,
                    desired = desired,
                    revision = revision,
                    createdAt = now(),
                    rejected = localOnly,
                ),
            )
            queued = queued || !localOnly
            if (account == LOCAL_CONTENTS && target == CONTENTS && desired) {
                localContentsQueued = true
            }
            return revision
        }

        suspend fun seedPlaylist(
            id: String,
            songs: List<SongItem>,
            appendMissing: Boolean = false,
        ) {
            seedPlaylistTracks(dao = this, playlistId = id, songs = songs, appendMissing = appendMissing)
        }
    }

    private suspend fun <T> mutate(action: suspend Mutation.() -> T): T {
        val prefs = preferences.first()
        val mutation = Mutation(prefs.accountIdentity(), syncEnabled = prefs[YtmSyncKey] != false)
        return database.withTransaction { mutation.action() }.also {
            if (mutation.queued) schedule()
            if (mutation.localContentsQueued && isNetworkAvailable()) {
                scope.launch {
                    localResult { drainLocalContentsOnly() }.onFailure {
                        Timber.w("Immediate local playlist contents drain failed (%s)", it.javaClass.simpleName)
                    }
                }
            }
            if (mutation.spotifyQueued) spotifyHook?.notifyOutboundQueued()
        }
    }

    /**
     * Drains only pending `LOCAL_CONTENTS` playlist-streaming mutations in-process when online so
     * multi-page playlists start streaming page 2 immediately without waiting for JobScheduler or
     * touching account mutations. If an immediate attempt fails with a retryable error, it sets a
     * short retry backoff (`nextAttemptAt`) and schedules a wakeup so WorkManager does not execute
     * a redundant immediate retry at 0 ms.
     */
    internal suspend fun drainLocalContentsOnly(
        sendMutation: suspend (LibraryMutation, PlaybackAuthState) -> Unit = ::send,
    ) = drainMutex.withLock {
        val pending =
            database
                .pendingLibraryMutations(LOCAL_CONTENTS)
                .filter { it.target == CONTENTS && (it.nextAttemptAt ?: 0) <= now() }
        for (mutation in pending) {
            val current = database.libraryMutation(mutation.account, mutation.target, mutation.targetId)
            if (current?.revision != mutation.revision) continue
            val auth = preferences.first().toPlaybackAuthState()
            val failure = localResult { sendMutation(mutation, auth) }.exceptionOrNull()
            var scheduledWakeupAt: Long? = null
            database.withTransaction {
                val latest = libraryMutation(mutation.account, mutation.target, mutation.targetId)
                if (latest?.revision == mutation.revision && latest.completedAt == null) {
                    when {
                        failure == null ->
                            saveLibraryMutation(latest.copy(completedAt = now(), nextAttemptAt = null))
                        failure.isRetryable() -> {
                            val retryAt = now() + IMMEDIATE_CONTENTS_RETRY_BACKOFF_MILLIS
                            saveLibraryMutation(latest.copy(nextAttemptAt = retryAt))
                            scheduledWakeupAt = retryAt
                        }
                        else ->
                            saveLibraryMutation(latest.copy(rejected = true))
                    }
                }
            }
            scheduledWakeupAt?.let(scheduleRetry)
            if (failure != null) Timber.w("Immediate playlist contents sync failed (%s)", failure.javaClass.simpleName)
        }
    }

    internal fun requestSync() {
        schedule()
    }

    private fun schedule() {
        workRequests.trySend(Unit)
    }

    internal suspend fun drain(
        remote: PlaylistRemote = YouTubePlaylistRemote,
        sendMutation: suspend (LibraryMutation, PlaybackAuthState) -> Unit = ::send,
    ): Boolean = drainMutex.withLock {
        while (true) {
            val account = preferences.first().syncAccount()
            val pending = database.pendingLibraryMutations(LOCAL_CONTENTS) +
                (account?.let { database.pendingLibraryMutations(it) } ?: emptyList())
            val playlistHeads = account?.let { database.pendingPlaylistEdits(it) }.orEmpty()
                .distinctBy { it.playlistId }.filterNot { it.blocked }
            val dueLikes = pending.filter { (it.nextAttemptAt ?: 0) <= now() }
            val duePlaylists = playlistHeads.filter { (it.nextAttemptAt ?: 0) <= now() }
            if (dueLikes.isEmpty() && duePlaylists.isEmpty()) {
                val earliest = (pending.mapNotNull { it.nextAttemptAt } + playlistHeads.mapNotNull { it.nextAttemptAt }).minOrNull()
                earliest?.let(scheduleRetry)
                database.deleteCompletedLibraryMutations(now() - COMPLETED_RETENTION_MILLIS)
                database.prunePlaylistEdits(now() - COMPLETED_RETENTION_MILLIS)
                val coverFiles = coverDirectory?.listFiles().orEmpty()
                    .filter { it.lastModified() < now() - COMPLETED_RETENTION_MILLIS }
                if (coverFiles.isNotEmpty()) {
                    val active = database.activeCoverFiles().toSet()
                    coverFiles.filterNot { it.name in active }.forEach { it.delete() }
                }
                return@withLock earliest == null
            }
            for (mutation in dueLikes) {
                val prefs = preferences.first()
                if (mutation.account != LOCAL_CONTENTS && mutation.account != prefs.syncAccount()) continue
                val current = database.libraryMutation(mutation.account, mutation.target, mutation.targetId)
                if (current?.revision != mutation.revision) continue
                val failure = localResult {
                    val auth = prefs.toPlaybackAuthState()
                    if (mutation.account == LOCAL_CONTENTS) sendMutation(mutation, auth)
                    else YouTube.withLibraryAuth(auth) { sendMutation(mutation, auth) }
                }.exceptionOrNull()
                database.withTransaction {
                    val latest = libraryMutation(mutation.account, mutation.target, mutation.targetId)
                    if (latest?.revision == mutation.revision && latest.completedAt == null) {
                        saveLibraryMutation(when {
                            failure == null -> latest.copy(completedAt = now(), nextAttemptAt = null)
                            failure.isRetryable() -> latest.copy(nextAttemptAt = now() + RETRY_MILLIS)
                            else -> latest.copy(rejected = true)
                        })
                    }
                }
                if (failure != null) Timber.w("Library sync failed (%s)", failure.javaClass.simpleName)
            }
            for (edit in duePlaylists) {
                val prefs = preferences.first()
                if (edit.account != prefs.syncAccount()) continue
                val failure = localResult {
                    playlistOutbox.apply(edit, prefs.toPlaybackAuthState(), {
                        if (preferences.first().syncAccount() != edit.account) throw SessionChanged()
                    }, remote)
                }.exceptionOrNull() ?: continue
                database.withTransaction {
                    val current = playlistEdit(edit.id) ?: return@withTransaction
                    if (current.kind == RENAME && current.value != edit.value) return@withTransaction
                    val retry = failure.isRetryable() ||
                        current.attempt != null && failure !is PlaylistEditConflict
                    updatePlaylistEdit(current.copy(nextAttemptAt = (now() + RETRY_MILLIS).takeIf { retry }, blocked = !retry))
                }
                Timber.w("Playlist sync failed (%s)", failure.javaClass.simpleName)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        true
    }

    private suspend fun send(mutation: LibraryMutation, auth: PlaybackAuthState) {
        val id = mutation.targetId
        when (mutation.target) {
            VIDEO -> YouTube.likeVideo(id, mutation.desired, auth).getOrThrow()
            PLAYLIST -> YouTube.likePlaylist(normalizeRemotePlaylistBrowseId(id).ifBlank { id }, mutation.desired, auth).getOrThrow()
            CHANNEL -> {
                val channel = id.takeIf { it.startsWith("UC") } ?: YouTube.artist(id, auth).getOrThrow().artist.channelId.orEmpty()
                check(channel.isNotBlank())
                if (preferences.first().syncAccount() != mutation.account) throw SessionChanged()
                YouTube.subscribeChannel(channel, mutation.desired, auth).getOrThrow()
            }
            ALBUM_CONTENTS -> {
                val current = database.libraryAlbumEntity(id)
                if (current?.bookmarkedAt != null && current.songCount == 0) {
                    val page = YouTube.album(id).getOrThrow()
                    database.withTransaction {
                        val latest = libraryAlbumEntity(id)
                        if (latest != null && latest.bookmarkedAt == current.bookmarkedAt && latest.songCount == 0) {
                            update(latest, page)
                        }
                    }
                }
            }
            CONTENTS -> if (mutation.desired) {
                val normalizedId = normalizeRemotePlaylistBrowseId(id).ifBlank { id }
                val cachedContinuation = pendingContinuations.remove(mutation.revision)
                streamRemotePlaylistContents(
                    hasSeededEntries = { database.playlistEntries(mutation.localId).isNotEmpty() },
                    initialContinuation = cachedContinuation,
                    fetchFirstPage = { YouTube.playlist(normalizedId).getOrThrow() },
                    fetchNextPage = { cont -> YouTube.playlistContinuation(cont, normalizedId).getOrThrow() },
                    commitPage = { songs, remoteCountHint ->
                        database.withTransaction {
                            val current = libraryMutation(mutation.account, mutation.target, mutation.targetId)
                            val playlist = getPlaylistById(mutation.localId)?.playlist
                            if (current?.revision != mutation.revision ||
                                current.completedAt != null ||
                                current.rejected ||
                                playlist?.id != mutation.localId ||
                                playlist.bookmarkedAt == null ||
                                playlist.browseId == null ||
                                !matchesNormalizedPlaylistBrowseId(playlist.browseId, normalizedId) ||
                                protectsPlaylistEdit(playlist.id, normalizedId, now() - PROPAGATION_MILLIS)
                            ) {
                                return@withTransaction false
                            }
                            if (songs.isNotEmpty()) {
                                Mutation(null).seedPlaylist(playlist.id, songs, appendMissing = true)
                            }
                            val currentCount = playlistSongIdsForAutoDownload(playlist.id).size
                            val updatedRemoteCount =
                                listOfNotNull(playlist.remoteSongCount, remoteCountHint, currentCount.takeIf { it > 0 }).maxOrNull()
                            val normalizedBrowse =
                                if (!playlist.isLocal && playlist.browseId != normalizedId) normalizedId else playlist.browseId
                            if (updatedRemoteCount != playlist.remoteSongCount || normalizedBrowse != playlist.browseId) {
                                update(playlist.copy(browseId = normalizedBrowse, remoteSongCount = updatedRemoteCount))
                            }
                            true
                        }
                    },
                )
            }
        }
    }
}

private val REMOTE_SONG_COUNT_REGEX = Regex("""\d+(?:[.,\s\u00A0\u202F']\d{3})+(?!\d)|\d+""")

internal suspend fun streamRemotePlaylistContents(
    hasSeededEntries: suspend () -> Boolean,
    initialContinuation: String?,
    fetchFirstPage: suspend () -> moe.rukamori.archivetune.innertube.pages.PlaylistPage,
    fetchNextPage: suspend (String) -> moe.rukamori.archivetune.innertube.pages.PlaylistContinuationPage,
    commitPage: suspend (songs: List<SongItem>, remoteCountHint: Int?) -> Boolean,
) {
    val seenContinuations = HashSet<String>()
    var pageCount = 0
    var usingSectionFallback = false
    var committedSongs = hasSeededEntries()

    suspend fun startFromFirstPage(): String? {
        val firstPage = fetchFirstPage()
        val remoteCount = parseRemoteSongCount(firstPage.playlist.songCountText)
        if (!commitPage(firstPage.songs, remoteCount)) return null
        if (firstPage.songs.isNotEmpty()) committedSongs = true
        val songsCont = firstPage.songsContinuation?.takeUnless(String::isBlank)
        usingSectionFallback = songsCont == null
        return songsCont ?: firstPage.continuation?.takeUnless(String::isBlank)
    }

    var continuation: String? =
        if (committedSongs && !initialContinuation.isNullOrBlank()) {
            try {
                seenContinuations.add(initialContinuation)
                pageCount++
                val page2 = fetchNextPage(initialContinuation)
                // Vibra: an empty page 2 means this was the suggestions section, not real pagination.
                usingSectionFallback = page2.songs.isEmpty()
                if (!commitPage(page2.songs, null)) return
                page2.continuation?.takeUnless(String::isBlank)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Retryable network/server errors should be retried later instead of issuing a second page-1 fetch immediately.
                if (error.isRetryable()) throw error
                // Cached continuation may have expired (e.g. HTTP 400); fall back cleanly to page 1.
                seenContinuations.clear()
                pageCount = 0
                startFromFirstPage()
            }
        } else {
            startFromFirstPage()
        }

    while (continuation != null && pageCount < 500) {
        if (!seenContinuations.add(continuation)) {
            if (usingSectionFallback && committedSongs) break
            error("Repeated playlist continuation")
        }
        pageCount++
        val nextPage =
            try {
                fetchNextPage(continuation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Vibra: only swallow non-transient failures of the suggestions fallback.
                if (usingSectionFallback && committedSongs && !error.isRetryable()) break
                throw error
            }
        if (usingSectionFallback && nextPage.songs.isEmpty() && committedSongs) {
            break
        }
        if (nextPage.songs.isNotEmpty()) {
            usingSectionFallback = false
            committedSongs = true
        }
        if (!commitPage(nextPage.songs, null)) return
        continuation = nextPage.continuation?.takeUnless(String::isBlank)
    }

    if (continuation != null && (!usingSectionFallback || !committedSongs)) {
        error("Playlist continuation limit exceeded")
    }
}

internal suspend fun clearPendingPlaylistContentsInTx(
    dao: moe.rukamori.archivetune.db.DatabaseDao,
    playlistId: String,
    browseId: String?,
    pendingContinuations: MutableMap<String, String>,
    completedAt: Long,
): Int {
    val normalizedId = browseId?.let(::normalizeRemotePlaylistBrowseId)?.takeIf { it.isNotBlank() }
    val candidateTargetIds =
        listOfNotNull(
            browseId?.takeIf { it.isNotBlank() },
            normalizedId,
            normalizedId?.let { "VL$it" },
        ).distinct()
    val matches = linkedMapOf<String, LibraryMutation>()
    dao.pendingLibraryMutations(LOCAL_CONTENTS)
        .filter { it.target == CONTENTS && (it.localId == playlistId || it.targetId in candidateTargetIds) }
        .forEach { matches[it.targetId] = it }
    candidateTargetIds.forEach { targetId ->
        val existing = dao.libraryMutation(LOCAL_CONTENTS, CONTENTS, targetId)
        if (existing != null && existing.completedAt == null && existing.localId == playlistId) {
            matches[existing.targetId] = existing
        }
    }
    var cleared = 0
    matches.values.forEach { pending ->
        pendingContinuations.remove(pending.revision)
        dao.saveLibraryMutation(pending.copy(desired = false, completedAt = completedAt, nextAttemptAt = null))
        cleared++
    }
    return cleared
}

/**
 * Atomically converts a read-only playlist (e.g. a shared YouTube playlist saved via link)
 * into an editable local playlist saved in the user's library, detaching remote YouTube bindings
 * (`browseId`, `setVideoId`, pending `LOCAL_CONTENTS`) and unfollowing the shared remote playlist
 * so subsequent YTM syncs do not recreate a read-only duplicate.
 */
internal suspend fun adoptReadOnlyPlaylistAsLocalInTx(
    dao: moe.rukamori.archivetune.db.DatabaseDao,
    playlist: PlaylistEntity,
    nowTime: LocalDateTime,
    completedAt: Long,
    pendingContinuations: MutableMap<String, String>,
    enqueuePlaylistUnbookmark: suspend (remoteId: String, localId: String) -> Unit,
): PlaylistEntity {
    if (playlist.isEditable) return playlist
    val oldBrowseId = playlist.browseId
    val normalizedOldBrowseId = oldBrowseId?.let(::normalizeRemotePlaylistBrowseId)?.takeIf { it.isNotBlank() }
    clearPendingPlaylistContentsInTx(
        dao = dao,
        playlistId = playlist.id,
        browseId = oldBrowseId,
        pendingContinuations = pendingContinuations,
        completedAt = completedAt,
    )
    if (!playlist.isLocal && normalizedOldBrowseId != null && playlist.bookmarkedAt != null) {
        enqueuePlaylistUnbookmark(normalizedOldBrowseId, playlist.id)
    }
    dao.playlistEntries(playlist.id).forEach { entry ->
        if (entry.setVideoId != null) {
            dao.update(entry.copy(setVideoId = null))
        }
    }
    val adopted =
        playlist.copy(
            browseId = null,
            isEditable = true,
            bookmarkedAt = playlist.bookmarkedAt ?: nowTime,
            isAutoSync = false,
            remoteSongCount = null,
            playEndpointParams = null,
            shuffleEndpointParams = null,
            radioEndpointParams = null,
            isHidden = false,
            lastUpdateTime = nowTime,
        )
    dao.update(adopted)
    return adopted
}

internal fun normalizeRemotePlaylistBrowseId(rawId: String): String =
    rawId.trim().removePrefix("VL")

internal fun matchesNormalizedPlaylistBrowseId(
    storedBrowseId: String?,
    targetBrowseId: String,
): Boolean {
    if (storedBrowseId.isNullOrBlank()) return false
    val normalizedStored = normalizeRemotePlaylistBrowseId(storedBrowseId).ifBlank { storedBrowseId.trim() }
    val normalizedTarget = normalizeRemotePlaylistBrowseId(targetBrowseId).ifBlank { targetBrowseId.trim() }
    return normalizedStored == normalizedTarget
}

internal fun parseRemoteSongCount(text: String?): Int? {
    if (text.isNullOrBlank()) return null
    val match = REMOTE_SONG_COUNT_REGEX.find(text)?.value ?: return null
    val digits =
        buildString(match.length) {
            for (ch in match) {
                if (ch in '0'..'9') append(ch)
            }
        }
    return digits.toIntOrNull()
}

internal fun resolveSongsToSeed(
    existingEntries: List<PlaylistSongMap>,
    incomingSongs: List<SongItem>,
    appendMissing: Boolean = false,
): List<SongItem> {
    if (incomingSongs.isEmpty()) return emptyList()
    if (existingEntries.isEmpty()) return incomingSongs
    if (!appendMissing) return emptyList()
    val existingSetIds = existingEntries.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }
    val existingSongIds = existingEntries.mapTo(HashSet()) { it.songId }
    val existingNoSetSongIds =
        existingEntries
            .asSequence()
            .filter { it.setVideoId.isNullOrBlank() }
            .mapTo(HashSet()) { it.songId }
    return incomingSongs.filter { song ->
        val setId = song.setVideoId?.takeIf(String::isNotBlank)
        if (setId != null) {
            if (!existingSetIds.add(setId)) {
                false
            } else {
                song.id !in existingNoSetSongIds
            }
        } else {
            existingSongIds.add(song.id)
        }
    }
}

internal suspend fun seedPlaylistTracks(
    dao: moe.rukamori.archivetune.db.DatabaseDao,
    playlistId: String,
    songs: List<SongItem>,
    appendMissing: Boolean = false,
): Int {
    val existingEntries = dao.playlistEntries(playlistId)
    val songsToInsert =
        resolveSongsToSeed(
            existingEntries = existingEntries,
            incomingSongs = songs,
            appendMissing = appendMissing,
        )
    if (songsToInsert.isEmpty()) return 0
    val startPosition = (existingEntries.maxOfOrNull { it.position } ?: -1) + 1
    songsToInsert.forEachIndexed { offset, song ->
        dao.insert(song.toMediaMetadata())
        dao.insert(
            PlaylistSongMap(
                playlistId = playlistId,
                songId = song.id,
                position = startPosition + offset,
                setVideoId = song.setVideoId,
            ),
        )
    }
    return songsToInsert.size
}

/**
 * Atomically saves or un-saves a remote YouTube/YTM playlist and seeds any loaded tracks in the
 * same database transaction so Room's millisecond `LocalDateTime` truncation can never skip seeding.
 */
internal suspend fun toggleRemotePlaylistInTx(
    dao: moe.rukamori.archivetune.db.DatabaseDao,
    playlist: PlaylistItem,
    songs: List<SongItem>,
    hasMoreSongs: Boolean = false,
    protectsEdit: suspend (localId: String, remoteId: String) -> Boolean = { _, _ -> false },
    enqueuePlaylistLike: suspend (remoteId: String, localId: String, desired: Boolean) -> Unit,
    enqueueContents: suspend (remoteId: String, localId: String, desired: Boolean) -> Unit,
    onSpotifyBookmarkToggled: suspend (localId: String, bookmarked: Boolean) -> Unit = { _, _ -> },
): PlaylistEntity {
    val normalizedId = normalizeRemotePlaylistBrowseId(playlist.id).ifBlank { playlist.id }
    val normalizedPlaylist = if (normalizedId == playlist.id) playlist else playlist.copy(id = normalizedId)
    val stored =
        dao.playlistEntityByBrowseId(normalizedId)
            ?: dao.playlistEntityByBrowseId("VL$normalizedId")
    if (stored != null) {
        if (!protectsEdit(stored.id, normalizedId)) {
            dao.update(stored, normalizedPlaylist)
        }
        val current =
            dao.playlistEntityByBrowseId(normalizedId)
                ?: dao.getPlaylistById(stored.id)?.playlist
                ?: stored
        val next = current.localToggleLike()
        dao.update(next)
        if (!current.isLocal) {
            enqueuePlaylistLike(normalizedId, current.id, next.bookmarkedAt != null)
            if (next.bookmarkedAt != null) {
                if (songs.isNotEmpty()) {
                    seedPlaylistTracks(
                        dao = dao,
                        playlistId = current.id,
                        songs = songs,
                        appendMissing = !next.isEditable,
                    )
                }
                val entriesCount = dao.playlistEntries(current.id).size
                val isIncomplete =
                    entriesCount == 0 ||
                        (!next.isEditable && next.remoteSongCount != null && entriesCount < next.remoteSongCount)
                val needsRemoteContents = isIncomplete || hasMoreSongs
                if (needsRemoteContents) {
                    enqueueContents(normalizedId, current.id, true)
                }
            } else {
                val pending =
                    dao.libraryMutation(LOCAL_CONTENTS, CONTENTS, normalizedId)
                        ?: dao.libraryMutation(LOCAL_CONTENTS, CONTENTS, "VL$normalizedId")
                if (pending != null && pending.completedAt == null) {
                    enqueueContents(pending.targetId, current.id, false)
                }
            }
            onSpotifyBookmarkToggled(current.id, next.bookmarkedAt != null)
        }
        return next
    } else {
        val created =
            PlaylistEntity(
                name = normalizedPlaylist.title,
                browseId = normalizedId,
                thumbnailUrl = normalizedPlaylist.thumbnail,
                isEditable = normalizedPlaylist.isEditable,
                remoteSongCount = parseRemoteSongCount(normalizedPlaylist.songCountText),
                playEndpointParams = normalizedPlaylist.playEndpoint?.params,
                shuffleEndpointParams = normalizedPlaylist.shuffleEndpoint?.params,
                radioEndpointParams = normalizedPlaylist.radioEndpoint?.params,
            ).localToggleLike()
        dao.insert(created)
        if (songs.isNotEmpty()) {
            seedPlaylistTracks(dao = dao, playlistId = created.id, songs = songs)
        }
        enqueuePlaylistLike(normalizedId, created.id, true)
        if (songs.isEmpty() || hasMoreSongs) {
            enqueueContents(normalizedId, created.id, true)
        }
        return created
    }
}

internal fun shouldAllowPlaylistSyncSession(
    allowAnonymous: Boolean,
    syncStillEnabled: Boolean,
    refreshAccount: String?,
    sessionIsCurrent: Boolean,
    identityIsCurrent: Boolean = sessionIsCurrent || refreshAccount == null,
): Boolean =
    if (allowAnonymous) {
        identityIsCurrent && (refreshAccount == null || sessionIsCurrent)
    } else {
        syncStillEnabled && sessionIsCurrent
    }

enum class LibrarySyncState { Pending, NeedsAttention, RemovalNeedsAttention }

enum class PlaylistSyncState { Pending, NeedsAttention, ConfirmCreation, ConfirmAddition }

data class PlaylistSyncStatus(val state: PlaylistSyncState, val editId: Long)

private class SessionChanged : IOException()

internal fun librarySyncShouldRetry(status: Int): Boolean = status == 401 || status == 403 || status == 408 || status == 429 || status in 500..599

private fun Throwable.isRetryable(): Boolean =
    when (this) {
        is ResponseException -> librarySyncShouldRetry(response.status.value)
        is IOException, is HttpRequestTimeoutException -> true
        else -> cause?.takeUnless { it === this }?.isRetryable() ?: false
    }

internal const val LIBRARY_WORK_NAME = "vibra-library-mutations"
private const val LIBRARY_WAKEUP = "vibra-library-wakeup"
private const val LIBRARY_RECOVERY = "vibra-library-recovery"

private fun hasActiveInternet(context: Context): Boolean =
    runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

private fun libraryNetwork() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

private fun scheduleLibraryWakeup(context: Context, at: Long) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        LIBRARY_WAKEUP,
        ExistingWorkPolicy.REPLACE,
        OneTimeWorkRequestBuilder<LibraryWakeupWorker>()
            .setConstraints(libraryNetwork())
            .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build(),
    )
}

private fun scheduleLibraryRecovery(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        LIBRARY_RECOVERY,
        ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<LibraryWakeupWorker>(15, TimeUnit.MINUTES)
            .setConstraints(libraryNetwork())
            .build(),
    )
}

class LibraryWakeupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        scheduleLibraryWork(applicationContext).await()
        return Result.success()
    }
}

internal fun scheduleLibraryWork(context: Context) =
    WorkManager.getInstance(context).enqueueUniqueWork(
        LIBRARY_WORK_NAME,
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequestBuilder<LibraryMutationWorker>()
            .setConstraints(libraryNetwork())
            .build(),
    )

private fun Preferences.syncAccount(): String? =
    if (this[YtmSyncKey] == false) null else accountIdentity()

private fun Preferences.accountIdentity(): String? {
    val auth = toPlaybackAuthState()
    if (!auth.hasLoginCookie) return null
    val identity = auth.dataSyncId?.let { "account:$it" } ?: "session:${auth.cookie}"
    return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).toHexString()
}

private suspend fun <T> localResult(action: suspend () -> T): Result<T> =
    try {
        Result.success(action())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

class LibraryMutationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val actions = EntryPointAccessors.fromApplication(applicationContext, LibraryMutationEntryPoint::class.java).libraryActions()
        actions.drain()
        return Result.success()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LibraryMutationEntryPoint {
    fun libraryActions(): LibraryActions
}
