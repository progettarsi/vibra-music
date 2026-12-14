/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.vibra.library.LibraryActions
import app.vibra.spotify.db.SpotifyLibraryOutbox
import app.vibra.spotify.db.SpotifyPlaylistLink
import app.vibra.spotify.db.SpotifyPlaylistOutbox
import app.vibra.spotify.db.SpotifyRemoteState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.ShowSpotifyPlaylistsKey
import moe.rukamori.archivetune.constants.SpotifyActiveAccountIdKey
import moe.rukamori.archivetune.constants.SpotifyBilateralSyncKey
import moe.rukamori.archivetune.constants.SpotifyMirrorRemovalsKey
import moe.rukamori.archivetune.constants.SpotifySessionExpiredKey
import moe.rukamori.archivetune.constants.SpotifySpDcKey
import moe.rukamori.archivetune.db.InternalDatabase
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.network.NetworkMonitor
import moe.rukamori.archivetune.spotify.SpotifyLibraryRepository
import moe.rukamori.archivetune.spotify.SpotifyWriteCapabilities
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Observable bilateral Spotify sync state for settings & library UI. */
data class SpotifySyncState(
    val running: Boolean = false,
    val phase: String = "idle",
    val processed: Int = 0,
    val total: Int = 0,
    val imported: Int = 0,
    val unmatched: Int = 0,
    val errors: Int = 0,
    val pendingOutbound: Int = 0,
    val blockedOutbound: Int = 0,
    val currentPlaylist: String? = null,
    val lastCompleted: Long = 0L,
    val sessionExpired: Boolean = false,
    val rateLimitedUntil: Long = 0L,
    val massRemovalWarning: String? = null,
    val lastError: String? = null,
    val capabilities: SpotifyWriteCapabilities = SpotifyWriteCapabilities(),
)

@Singleton
class SpotifySyncRepository
    @Inject
    constructor(
        private val library: SpotifyLibraryRepository,
        private val database: MusicDatabase,
        private val libraryActions: LibraryActions,
        private val network: NetworkMonitor,
        private val listeningHistoryImporter: dagger.Lazy<app.vibra.stats.ListeningHistoryImporter>,
        @ApplicationContext private val context: Context,
    ) : SpotifyMutationHook {
        private val scope =
            CoroutineScope(
                SupervisorJob() + Dispatchers.IO + app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("SpotifySyncRepository"),
            )
        private val mutex = Mutex()
        private val mutable = MutableStateFlow(SpotifySyncState())
        val state: StateFlow<SpotifySyncState> = mutable.asStateFlow()

        @Volatile private var job: Job? = null
        @Volatile private var generation = 0
        @Volatile private var started = false
        @Volatile private var lastForegroundDeltaAt = 0L
        private val outboundTriggers = Channel<Unit>(Channel.CONFLATED)

        /** Optional callback notified once per sync completion so AlgoEngine refreshes once (never per-page). */
        @Volatile
        var onSyncCompleted: (() -> Unit)? = null

        private val ytmBridge =
            object : YtmMirrorBridge {
                override suspend fun isYtmSignedIn(): Boolean =
                    hasYouTubeLoginCookie(context.dataStore.data.first()[InnerTubeCookieKey])

                override suspend fun mirrorUnlikeSong(songId: String) {
                    libraryActions.changeSong(songId, suppressSpotifyHook = true) { song ->
                        if (song.liked) song.copy(liked = false, likedDate = null) else song
                    }
                }

                override suspend fun mirrorUnsaveAlbum(albumId: String) {
                    val album = database.libraryAlbumEntity(albumId) ?: return
                    if (album.bookmarkedAt != null) {
                        libraryActions.toggleAlbum(album, suppressSpotifyHook = true)
                    }
                }

                override suspend fun mirrorUnfollowArtist(artistId: String) {
                    val artist = database.getArtistById(artistId) ?: return
                    if (artist.bookmarkedAt != null) {
                        libraryActions.toggleArtist(artist, suppressSpotifyHook = true)
                    }
                }

                override suspend fun mirrorAddPlaylistSongs(playlistId: String, songIds: List<String>) {
                    if (songIds.isNotEmpty()) {
                        libraryActions.addPlaylistSongs(
                            playlistId,
                            songIds,
                            allowDuplicates = true,
                            suppressSpotifyHook = true,
                            prependToTop = false,
                        )
                    }
                }

                override suspend fun mirrorRemovePlaylistEntries(playlistId: String, entryIds: Set<Int>) {
                    if (entryIds.isNotEmpty()) {
                        libraryActions.removePlaylistSongs(playlistId, entryIds = entryIds, suppressSpotifyHook = true)
                    }
                }
            }

        private val engine =
            SpotifySyncEngine(
                database = database,
                transport = library.transport,
                ytmMirror = ytmBridge,
                authenticatedCall = { block -> library.withAuthenticatedCall { block() } },
            )

        @Synchronized
        fun start() {
            if (started) return
            started = true
            libraryActions.spotifyHook = this

            // Debounced outbound trigger (1.5s coalesce window for rapid toggles / multi-song playlist edits).
            scope.launch {
                for (ignored in outboundTriggers) {
                    delay(OUTBOUND_DEBOUNCE_MS)
                    outboundTriggers.tryReceive()
                    if (context.dataStore.data.first()[SpotifySpDcKey].isNullOrBlank()) continue
                    runCatching { scheduleSpotifyImmediateSync(context, forceFull = false) }
                        .onFailure { Timber.w("Could not schedule Spotify drain (%s)", it.javaClass.simpleName) }
                    if (network.isCurrentlyOnline()) {
                        sync(automatic = true)
                    }
                }
            }

            // Observe Spotify sign-in / sign-out transitions.
            scope.launch {
                context.dataStore.data
                    .map { it[SpotifySpDcKey] }
                    .distinctUntilChanged()
                    .collect { spDc ->
                        generation++
                        job?.cancelAndJoin()
                        job = null
                        lastForegroundDeltaAt = 0L
                        mutable.value = SpotifySyncState()
                        if (spDc.isNullOrBlank()) {
                            runCatching { cancelAllSpotifyWork(context) }
                            database.algo.clearSpotifyImported(app.vibra.algo.SPOTIFY_TOP_SONG)
                        } else {
                            runCatching { scheduleSpotifyPeriodicSync(context) }
                            sync(automatic = false)
                        }
                    }
            }

            // Observe pending outbound count for UI status badge.
            scope.launch {
                @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                context.dataStore.data
                    .map { it[SpotifyActiveAccountIdKey] }
                    .distinctUntilChanged()
                    .flatMapLatest { accountId ->
                        if (accountId.isNullOrBlank()) {
                            flowOf(0)
                        } else {
                            kotlinx.coroutines.flow.combine(
                                database.spotifySync.observePendingLibraryOutboxCount(accountId),
                                database.spotifySync.observePendingPlaylistOutboxCount(accountId),
                            ) { libCount, plCount -> libCount + plCount }
                        }
                    }.collect { pending ->
                        mutable.update { it.copy(pendingOutbound = pending) }
                    }
            }

            // Trigger delta sync when connectivity returns.
            scope.launch {
                network.isOnline.distinctUntilChanged().collect { online ->
                    if (online) sync(automatic = true)
                }
            }

            // Foreground ON_START lifecycle hook + ON_STOP background handoff so OS freeze/kill never stalls an active import.
            scope.launch(Dispatchers.Main) {
                ProcessLifecycleOwner.get().lifecycle.addObserver(
                    object : DefaultLifecycleObserver {
                        override fun onStart(owner: LifecycleOwner) {
                            scope.launch {
                                val elapsed = System.currentTimeMillis() - lastForegroundDeltaAt
                                val accountId = activeAccountId()
                                val hasResume = accountId != null && readCursors(accountId).let { it.likedResumeOffset > 0 || it.hasIncompletePlaylists() }
                                if (hasResume || elapsed >= FOREGROUND_MIN_INTERVAL_MS) {
                                    sync(automatic = true)
                                }
                            }
                        }

                        override fun onStop(owner: LifecycleOwner) {
                            if (mutable.value.running) {
                                runCatching { scheduleSpotifyContinuation(context) }
                            }
                        }
                    },
                )
            }
        }

        /** Flow of Spotify playlist IDs currently linked/fused into Room for the active account. */
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        fun observeLinkedSpotifyPlaylistIds(): Flow<Set<String>> =
            context.dataStore.data
                .map { it[SpotifyActiveAccountIdKey] }
                .distinctUntilChanged()
                .flatMapLatest { accountId ->
                    if (accountId.isNullOrBlank()) {
                        flowOf(emptySet())
                    } else {
                        database.spotifySync.observeLinkedSpotifyPlaylistIds(accountId).map { it.toSet() }
                    }
                }

        @Synchronized
        fun sync(
            automatic: Boolean = false,
            confirmMassRemovals: Boolean = false,
        ) {
            if (job?.isActive == true) return
            val epoch = generation
            job =
                scope.launch {
                    runSyncInternal(
                        automatic = automatic,
                        forceFull = !automatic,
                        confirmMassRemovals = confirmMassRemovals,
                        epoch = epoch,
                    )
                }
        }

        fun confirmMassRemovalAndSync() {
            sync(automatic = false, confirmMassRemovals = true)
        }

        /** Outcome signal for [SpotifySyncWorker] to distinguish clean completion vs transient retry. */
        enum class WorkerRunStatus { DONE, RETRY }

        /** Invoked by [SpotifySyncWorker] in background / continuation / cooldown runs. */
        suspend fun runSyncFromWorker(forceFull: Boolean = false): WorkerRunStatus {
            val prefs = context.dataStore.data.first()
            if (prefs[SpotifySpDcKey].isNullOrBlank()) return WorkerRunStatus.DONE
            if (!network.isCurrentlyOnline()) return WorkerRunStatus.RETRY
            if (mutex.isLocked) {
                // Another sync is actively running in-process; ask WorkManager to retry cleanly if it dies in background.
                return WorkerRunStatus.RETRY
            }
            val outcome =
                runSyncInternal(
                    automatic = !forceFull,
                    forceFull = forceFull,
                    confirmMassRemovals = false,
                    fromWorker = true,
                    epoch = generation,
                )
            // Null outcome while still connected & online indicates a transient crash or lock race; retry with backoff.
            return if (outcome == null && mutable.value.phase == "error") WorkerRunStatus.RETRY else WorkerRunStatus.DONE
        }

        private suspend fun runSyncInternal(
            automatic: Boolean,
            forceFull: Boolean,
            confirmMassRemovals: Boolean,
            fromWorker: Boolean = false,
            epoch: Int,
        ): SpotifySyncOutcome? {
            if (!mutex.tryLock()) return null
            try {
                val prefs = context.dataStore.data.first()
                if (prefs[SpotifySpDcKey].isNullOrBlank()) return null
                if (!network.isCurrentlyOnline()) return null

                if (automatic && prefs[SpotifySessionExpiredKey] == true) {
                    val recovered = library.trySilentReconnectIfExpired()
                    if (!recovered) {
                        mutable.update { it.copy(sessionExpired = true, phase = "session_expired") }
                        return null
                    }
                }

                val session = library.restoreSession()
                if (!session.isAuthenticated) {
                    val expired = library.sessionExpired.value
                    Log.w(TAG, "runSyncInternal aborted: not_authenticated expired=$expired")
                    mutable.update { it.copy(running = false, sessionExpired = expired, phase = if (expired) "session_expired" else "error") }
                    return null
                }

                val accountId =
                    prefs[SpotifyActiveAccountIdKey]?.takeIf { it.isNotBlank() }
                        ?: library.withAuthenticatedCall { library.transport.me().getOrThrow().id }.also { id ->
                            if (id.isNotBlank()) {
                                context.dataStore.edit { it[SpotifyActiveAccountIdKey] = id }
                            }
                        }
                if (accountId.isBlank()) {
                    Log.w(TAG, "runSyncInternal aborted: empty_account_id")
                    return null
                }

                // Clear DataStore delta fast-path cursors AFTER resolving accountId on post-restore boot.
                if (InternalDatabase.restoredSinceBoot) {
                    clearDeltaCursors(accountId)
                    InternalDatabase.restoredSinceBoot = false
                }

                val nowMs = System.currentTimeMillis()
                val cooldownKey = longPreferencesKey("spotify_cooldown_until_$accountId")
                val cooldownUntil = context.dataStore.data.first()[cooldownKey] ?: 0L
                if (automatic && cooldownUntil > nowMs) {
                    mutable.update { it.copy(rateLimitedUntil = cooldownUntil) }
                    return null
                }

                val cursors = readCursors(accountId)
                val completedKey = longPreferencesKey("spotify_sync_completed_$accountId")
                val lastCompleted = context.dataStore.data.first()[completedKey] ?: 0L
                val isFirstSync = lastCompleted == 0L
                val isResumingChunk = cursors.likedResumeOffset > 0 || cursors.hasIncompletePlaylists()
                // Never throttle WorkManager cooldown/continuation wakeups or resumed multi-chunk sweeps.
                if (automatic && !fromWorker && !isResumingChunk &&
                    nowMs - lastForegroundDeltaAt < FOREGROUND_MIN_INTERVAL_MS && !hasPendingOutbound(accountId)
                ) {
                    return null
                }

                // Cold-start boost: on first Spotify connection, kick off Top Tracks / Top Artists /
                // Recently Played import immediately in parallel so AlgoEngine & Stats populate in seconds.
                if (isFirstSync) {
                    scope.launch {
                        runCatching { listeningHistoryImporter.get().importSpotifyListeningStats(forceFull = false) }
                    }
                }
                lastForegroundDeltaAt = nowMs
                val currentPrefs = context.dataStore.data.first()
                val options =
                    SpotifySyncOptions(
                        bilateralEnabled = currentPrefs[SpotifyBilateralSyncKey] != false,
                        mirrorRemovals = currentPrefs[SpotifyMirrorRemovalsKey] == true,
                        syncPlaylists = currentPrefs[PlaylistsOffKey] != true,
                        forceFullSweep = forceFull,
                        confirmMassRemovals = confirmMassRemovals,
                        includeTopTracks = false,
                    )
                Log.i(
                    TAG,
                    "sync start: auto=$automatic forceFull=$forceFull fromWorker=$fromWorker syncPlaylists=${options.syncPlaylists} bilateral=${options.bilateralEnabled} resumeOffset=${cursors.likedResumeOffset} incompletePlaylists=${cursors.playlistCheckpoints.size}",
                )

                mutable.update {
                    it.copy(
                        running = true,
                        phase = "starting",
                        processed = 0,
                        total = 0,
                        imported = 0,
                        unmatched = 0,
                        errors = 0,
                        currentPlaylist = null,
                        lastCompleted = lastCompleted,
                        sessionExpired = false,
                        rateLimitedUntil = 0L,
                        massRemovalWarning = null,
                        lastError = null,
                    )
                }

                val outcome =
                    engine.runSync(
                        accountId = accountId,
                        cursors = cursors,
                        options = options,
                        onProgress = { progress ->
                            if (epoch == generation) {
                                mutable.update {
                                    it.copy(
                                        running = true,
                                        phase = progress.phase,
                                        processed = progress.processed,
                                        total = progress.total,
                                        imported = progress.imported,
                                        unmatched = progress.unmatched,
                                        errors = progress.errors,
                                        currentPlaylist = progress.currentPlaylist,
                                    )
                                }
                            }
                        },
                        onCheckpointPersist = { updated ->
                            if (epoch == generation) {
                                writeCursors(accountId, updated)
                            }
                        },
                    )

                if (epoch != generation) return outcome

                writeCursors(accountId, outcome.updatedCursors)
                val doneAt = System.currentTimeMillis()
                context.dataStore.edit { editPrefs ->
                    if (outcome.rateLimitedUntilMs > doneAt) {
                        editPrefs[cooldownKey] = outcome.rateLimitedUntilMs
                    } else {
                        editPrefs.remove(cooldownKey)
                    }
                    if (outcome.sessionExpired) {
                        editPrefs[SpotifySessionExpiredKey] = true
                    }
                    if (outcome.complete && outcome.errors == 0) {
                        editPrefs[completedKey] = doneAt
                    }
                }

                val finalPhase =
                    when {
                        outcome.sessionExpired -> "session_expired"
                        outcome.rateLimitedUntilMs > doneAt -> "rate_limited"
                        outcome.massRemovalWarning != null -> "needs_confirmation"
                        outcome.needsContinuation -> "continuing"
                        outcome.complete && outcome.unmatched == 0 -> "complete"
                        else -> "partial"
                    }

                mutable.update {
                    it.copy(
                        running = false,
                        phase = finalPhase,
                        processed = outcome.processed,
                        imported = outcome.imported,
                        unmatched = outcome.unmatched,
                        errors = outcome.errors,
                        pendingOutbound = outcome.remainingPendingOutbound,
                        blockedOutbound = outcome.blockedOutbound,
                        currentPlaylist = null,
                        lastCompleted = if (outcome.complete) doneAt else lastCompleted,
                        sessionExpired = outcome.sessionExpired,
                        rateLimitedUntil = outcome.rateLimitedUntilMs,
                        massRemovalWarning = outcome.massRemovalWarning,
                        lastError = outcome.lastError,
                        capabilities = outcome.capabilities,
                    )
                }

                if (outcome.rateLimitedUntilMs > doneAt) {
                    runCatching {
                        scheduleSpotifyCooldownWakeup(context, outcome.rateLimitedUntilMs - doneAt)
                    }
                } else if (outcome.needsContinuation) {
                    runCatching { scheduleSpotifyContinuation(context) }
                }

                Log.i(
                    TAG,
                    "sync end: phase=$finalPhase processed=${outcome.processed} imported=${outcome.imported} unmatched=${outcome.unmatched} errors=${outcome.errors} cont=${outcome.needsContinuation} pendingOut=${outcome.remainingPendingOutbound} blockedOut=${outcome.blockedOutbound}",
                )
                onSyncCompleted?.invoke()
                if (outcome.complete && !outcome.sessionExpired) {
                    scope.launch {
                        listeningHistoryImporter.get().importSpotifyListeningStats()
                    }
                }
                return outcome
            } catch (e: CancellationException) {
                mutable.update { current ->
                    if (current.running) current.copy(running = false, phase = "idle", currentPlaylist = null) else current
                }
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "sync crashed: ${e.javaClass.simpleName}")
                Timber.w("Spotify sync failed (%s)", e.javaClass.simpleName)
                mutable.update {
                    it.copy(
                        running = false,
                        phase = "error",
                        currentPlaylist = null,
                        errors = it.errors + 1,
                        lastError = e.javaClass.simpleName,
                    )
                }
                return null
            } finally {
                mutable.update { it.copy(running = false, currentPlaylist = null) }
                mutex.unlock()
            }
        }

        // ── Manual Playlist Link / Unlink ────────────────────────────────

        suspend fun unlinkPlaylistFromSpotify(localPlaylistId: String) {
            val accountId = activeAccountId() ?: return
            database.withTransaction {
                database.spotifySync.markPlaylistUnlinkedByUser(accountId, localPlaylistId, System.currentTimeMillis())
                database.spotifySync.pendingPlaylistOutboxForPlaylist(accountId, localPlaylistId).forEach {
                    database.spotifySync.deletePlaylistOutbox(it.id)
                }
            }
        }

        suspend fun linkPlaylistToSpotify(localPlaylistId: String, spotifyPlaylistId: String, writable: Boolean) {
            val accountId = activeAccountId() ?: return
            database.spotifySync.upsertPlaylistLink(
                SpotifyPlaylistLink(
                    accountId = accountId,
                    spotifyPlaylistId = spotifyPlaylistId,
                    localPlaylistId = localPlaylistId,
                    ownerId = if (writable) accountId else "",
                    writable = writable,
                    unlinkedByUser = false,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            sync(automatic = false)
        }

        suspend fun isPlaylistLinkedToSpotify(localPlaylistId: String): Boolean {
            val accountId = activeAccountId() ?: return false
            return database.spotifySync.playlistLinkByLocalId(accountId, localPlaylistId) != null
        }

        // ── Settings Toggles & Safe Logout Cleanup ───────────────────────

        fun setPlaylistsEnabled(enabled: Boolean) {
            scope.launch {
                context.dataStore.edit {
                    it[ShowSpotifyPlaylistsKey] = enabled
                    it[PlaylistsOffKey] = !enabled
                }
                if (enabled) sync(automatic = false) else removeImportedPlaylists()
            }
        }

        fun setBilateralSyncEnabled(enabled: Boolean) {
            scope.launch {
                context.dataStore.edit { it[SpotifyBilateralSyncKey] = enabled }
                if (enabled) notifyOutboundQueued()
            }
        }

        fun setMirrorRemovalsEnabled(enabled: Boolean) {
            scope.launch {
                context.dataStore.edit { it[SpotifyMirrorRemovalsKey] = enabled }
            }
        }

        /**
         * Removes ONLY untouched Spotify-only playlists (browseId == null && isUntouchedImport)
         * and clears outbound queues & Spotify links on sign-out. Never deletes fused YTM
         * playlists or user-edited playlists.
         */
        suspend fun removeImportedPlaylists(clearAccountState: Boolean = false) {
            generation++
            job?.cancelAndJoin()
            val accountId = activeAccountId()
            if (clearAccountState && accountId != null) {
                runCatching { cancelAllSpotifyWork(context) }
                database.withTransaction {
                    database.spotifySync.clearLibraryOutbox(accountId)
                    database.spotifySync.clearPlaylistOutbox(accountId)
                    database.spotifySync.clearRemoteState(accountId)
                    database.spotifySync.clearPlaylistLinks(accountId)
                }
            }
            for (playlistId in database.spotifyImportedIds("playlist")) {
                database.withTransaction {
                    val playlist = getPlaylistById(playlistId)
                    if (playlist == null) {
                        deleteSpotifyImport("playlist", playlistId)
                        deleteSpotifyImportBySource(PLAYLIST_SNAPSHOT, playlistId)
                        return@withTransaction
                    }
                    val songs = playlistEntries(playlistId).map { it.songId }
                    val snapshot = spotifyImportValue(PLAYLIST_SNAPSHOT, playlistId)
                    if (!isUntouchedImport(playlist.playlist.browseId, songs, snapshot)) return@withTransaction
                    delete(playlist.playlist)
                    deleteSpotifyImport("playlist", playlistId)
                    deleteSpotifyImportBySource(PLAYLIST_SNAPSHOT, playlistId)
                }
            }
        }

        // ── Atomic In-Transaction SpotifyMutationHook Implementation ─────

        override suspend fun onSongLikeChangedInTx(database: MusicDatabase, songId: String, liked: Boolean): Boolean {
            val accountId = activeBilateralAccountId() ?: return false
            val existingRemote = database.spotifySync.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, songId)?.remoteId
                ?: database.spotifySync.matchByLocal(app.vibra.spotify.db.SpotifyMatchCache.KIND_TRACK, songId)?.sourceId
            database.spotifySync.upsertLibraryOutbox(
                SpotifyLibraryOutbox(
                    accountId = accountId,
                    kind = SpotifyRemoteState.KIND_LIKED_TRACK,
                    localId = songId,
                    remoteId = existingRemote,
                    desired = liked,
                    revision = UUID.randomUUID().toString(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }

        override suspend fun onAlbumSavedChangedInTx(database: MusicDatabase, albumId: String, saved: Boolean): Boolean {
            val accountId = activeBilateralAccountId() ?: return false
            val existingRemote = database.spotifySync.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_ALBUM, albumId)?.remoteId
                ?: database.spotifySync.matchByLocal(app.vibra.spotify.db.SpotifyMatchCache.KIND_ALBUM, albumId)?.sourceId
            database.spotifySync.upsertLibraryOutbox(
                SpotifyLibraryOutbox(
                    accountId = accountId,
                    kind = SpotifyRemoteState.KIND_ALBUM,
                    localId = albumId,
                    remoteId = existingRemote,
                    desired = saved,
                    revision = UUID.randomUUID().toString(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }

        override suspend fun onArtistFollowedChangedInTx(database: MusicDatabase, artistId: String, followed: Boolean): Boolean {
            val accountId = activeBilateralAccountId() ?: return false
            val existingRemote = database.spotifySync.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_ARTIST, artistId)?.remoteId
                ?: database.spotifySync.matchByLocal(app.vibra.spotify.db.SpotifyMatchCache.KIND_ARTIST, artistId)?.sourceId
            database.spotifySync.upsertLibraryOutbox(
                SpotifyLibraryOutbox(
                    accountId = accountId,
                    kind = SpotifyRemoteState.KIND_ARTIST,
                    localId = artistId,
                    remoteId = existingRemote,
                    desired = followed,
                    revision = UUID.randomUUID().toString(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }

        override suspend fun onPlaylistCreatedInTx(
            database: MusicDatabase,
            playlistId: String,
            name: String,
            publish: Boolean,
        ): Boolean {
            if (!publish) return false // Carbon P1-1: never silently push local-only scratch playlists!
            val accountId = activeBilateralAccountId() ?: return false
            // Idempotency guard (Neon P1-7): never duplicate CREATE if already linked or pending CREATE.
            if (database.spotifySync.playlistLinkByLocalId(accountId, playlistId) != null) return false
            val existingPending = database.spotifySync.pendingPlaylistOutboxForPlaylist(accountId, playlistId)
            if (existingPending.any { it.action == SpotifyPlaylistOutbox.ACTION_CREATE }) return false

            val ts = System.currentTimeMillis()
            database.spotifySync.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = playlistId,
                    action = SpotifyPlaylistOutbox.ACTION_CREATE,
                    value = name,
                    revision = UUID.randomUUID().toString(),
                    createdAt = ts,
                ),
            )
            // Also enqueue existing non-local tracks when publishing an existing local playlist to Spotify.
            database.playlistEntries(playlistId).forEach { entry ->
                val isLocalSong = database.getSongById(entry.songId)?.song?.isLocal == true
                if (!isLocalSong) {
                    database.spotifySync.insertPlaylistOutbox(
                        SpotifyPlaylistOutbox(
                            accountId = accountId,
                            localPlaylistId = playlistId,
                            action = SpotifyPlaylistOutbox.ACTION_ADD,
                            songId = entry.songId,
                            entryId = entry.id,
                            revision = UUID.randomUUID().toString(),
                            createdAt = ts,
                        ),
                    )
                }
            }
            return true
        }

        override suspend fun onPlaylistRenamedInTx(database: MusicDatabase, playlistId: String, newName: String): Boolean {
            val accountId = activeBilateralAccountId() ?: return false
            val link = database.spotifySync.playlistLinkByLocalId(accountId, playlistId)
            val pending = database.spotifySync.pendingPlaylistOutboxForPlaylist(accountId, playlistId)
            val hasPendingCreate = pending.any { it.action == SpotifyPlaylistOutbox.ACTION_CREATE }
            if (link == null && !hasPendingCreate) return false
            if (link != null && !link.writable) return false

            val existingRename = pending.firstOrNull { it.action == SpotifyPlaylistOutbox.ACTION_RENAME }
            if (existingRename != null) {
                database.spotifySync.updatePlaylistOutbox(
                    existingRename.copy(value = newName, revision = UUID.randomUUID().toString(), nextAttemptAt = null, blocked = false),
                )
            } else {
                database.spotifySync.insertPlaylistOutbox(
                    SpotifyPlaylistOutbox(
                        accountId = accountId,
                        localPlaylistId = playlistId,
                        spotifyPlaylistId = link?.spotifyPlaylistId,
                        action = SpotifyPlaylistOutbox.ACTION_RENAME,
                        value = newName,
                        revision = UUID.randomUUID().toString(),
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
            return true
        }

        override suspend fun onPlaylistSongsAddedInTx(
            database: MusicDatabase,
            playlistId: String,
            songIds: List<String>,
        ): Boolean {
            if (songIds.isEmpty()) return false
            val accountId = activeBilateralAccountId() ?: return false
            val link = database.spotifySync.playlistLinkByLocalId(accountId, playlistId)
            val hasPendingCreate =
                database.spotifySync.pendingPlaylistOutboxForPlaylist(accountId, playlistId)
                    .any { it.action == SpotifyPlaylistOutbox.ACTION_CREATE }
            if (link == null && !hasPendingCreate) return false
            if (link != null && !link.writable) return false

            val ts = System.currentTimeMillis()
            var enqueuedAny = false
            songIds.forEach { songId ->
                val isLocalSong = database.getSongById(songId)?.song?.isLocal == true
                if (!isLocalSong) {
                    database.spotifySync.insertPlaylistOutbox(
                        SpotifyPlaylistOutbox(
                            accountId = accountId,
                            localPlaylistId = playlistId,
                            spotifyPlaylistId = link?.spotifyPlaylistId,
                            action = SpotifyPlaylistOutbox.ACTION_ADD,
                            songId = songId,
                            revision = UUID.randomUUID().toString(),
                            createdAt = ts,
                        ),
                    )
                    enqueuedAny = true
                }
            }
            return enqueuedAny
        }

        override suspend fun onPlaylistSongsRemovedInTx(
            database: MusicDatabase,
            playlistId: String,
            songIds: List<String>,
        ): Boolean {
            if (songIds.isEmpty()) return false
            val accountId = activeBilateralAccountId() ?: return false
            val link = database.spotifySync.playlistLinkByLocalId(accountId, playlistId)
            val hasPendingCreate =
                database.spotifySync.pendingPlaylistOutboxForPlaylist(accountId, playlistId)
                    .any { it.action == SpotifyPlaylistOutbox.ACTION_CREATE }
            if (link == null && !hasPendingCreate) return false
            if (link != null && !link.writable) return false

            val ts = System.currentTimeMillis()
            var queuedAny = false
            songIds.forEach { songId ->
                val pendingAdd =
                    database.spotifySync.latestUnattemptedPlaylistAddForSong(
                        accountId = accountId,
                        localPlaylistId = playlistId,
                        songId = songId,
                    )
                if (pendingAdd != null) {
                    // Coalesce offline ADD + REMOVE of the same un-sent track cleanly.
                    database.spotifySync.deletePlaylistOutbox(pendingAdd.id)
                } else {
                    val knownUid =
                        link?.spotifyPlaylistId?.let { spPlId ->
                            database.spotifySync.remoteStateByScopeAndLocalId(
                                accountId = accountId,
                                kind = SpotifyRemoteState.KIND_PLAYLIST_ITEM,
                                parentId = spPlId,
                                localId = songId,
                            )?.remoteExtra
                        }
                    database.spotifySync.insertPlaylistOutbox(
                        SpotifyPlaylistOutbox(
                            accountId = accountId,
                            localPlaylistId = playlistId,
                            spotifyPlaylistId = link?.spotifyPlaylistId,
                            action = SpotifyPlaylistOutbox.ACTION_REMOVE,
                            songId = songId,
                            remoteUid = knownUid,
                            revision = UUID.randomUUID().toString(),
                            createdAt = ts,
                        ),
                    )
                    queuedAny = true
                }
            }
            return queuedAny
        }

        override suspend fun onPlaylistSongMovedInTx(
            database: MusicDatabase,
            playlistId: String,
            songId: String,
            entryId: Int,
            beforeEntryId: Int?,
            afterEntryId: Int?,
            beforeSongId: String?,
            afterSongId: String?,
            toEnd: Boolean,
        ): Boolean {
            val accountId = activeBilateralAccountId() ?: return false
            val link = database.spotifySync.playlistLinkByLocalId(accountId, playlistId)
            val hasPendingCreate =
                database.spotifySync.pendingPlaylistOutboxForPlaylist(accountId, playlistId)
                    .any { it.action == SpotifyPlaylistOutbox.ACTION_CREATE }
            if (link == null && !hasPendingCreate) return false
            if (link != null && !link.writable) return false

            val anchorValue =
                when {
                    toEnd -> null
                    !afterSongId.isNullOrBlank() -> "$MOVE_AFTER_PREFIX$afterSongId"
                    !beforeSongId.isNullOrBlank() -> "$MOVE_BEFORE_PREFIX$beforeSongId"
                    else -> null
                }
            database.spotifySync.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = playlistId,
                    spotifyPlaylistId = link?.spotifyPlaylistId,
                    action = SpotifyPlaylistOutbox.ACTION_MOVE,
                    value = anchorValue,
                    songId = songId,
                    entryId = entryId,
                    beforeEntryId = beforeEntryId,
                    afterEntryId = afterEntryId,
                    toEnd = toEnd,
                    revision = UUID.randomUUID().toString(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }

        override suspend fun onPlaylistBookmarkToggledInTx(
            database: MusicDatabase,
            playlistId: String,
            bookmarked: Boolean,
        ): Boolean {
            if (bookmarked) return false
            val accountId = activeBilateralAccountId() ?: return false
            val link = database.spotifySync.playlistLinkByLocalId(accountId, playlistId) ?: return false
            database.spotifySync.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = playlistId,
                    spotifyPlaylistId = link.spotifyPlaylistId,
                    action = SpotifyPlaylistOutbox.ACTION_UNFOLLOW,
                    revision = UUID.randomUUID().toString(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }

        override suspend fun onPlaylistRemovedInTx(database: MusicDatabase, playlistId: String): Boolean {
            val accountId = activeBilateralAccountId() ?: return false
            val pending = database.spotifySync.pendingPlaylistOutboxForPlaylist(accountId, playlistId)
            val link = database.spotifySync.playlistLinkByLocalId(accountId, playlistId)
            val pendingCreate = pending.firstOrNull { it.action == SpotifyPlaylistOutbox.ACTION_CREATE }
            pending.filter { it.action != SpotifyPlaylistOutbox.ACTION_CREATE }.forEach {
                database.spotifySync.deletePlaylistOutbox(it.id)
            }
            if (pendingCreate != null && pendingCreate.attempt == null && link == null) {
                database.spotifySync.deletePlaylistOutbox(pendingCreate.id)
                return false
            }
            if (link == null) return false
            database.spotifySync.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = playlistId,
                    spotifyPlaylistId = link.spotifyPlaylistId,
                    action = if (link.writable) SpotifyPlaylistOutbox.ACTION_DELETE else SpotifyPlaylistOutbox.ACTION_UNFOLLOW,
                    revision = UUID.randomUUID().toString(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            return true
        }

        override fun notifyOutboundQueued() {
            outboundTriggers.trySend(Unit)
        }

        // ── Helpers ──────────────────────────────────────────────────────

        private suspend fun activeAccountId(): String? {
            val prefs = context.dataStore.data.first()
            if (prefs[SpotifySpDcKey].isNullOrBlank()) return null
            return prefs[SpotifyActiveAccountIdKey]?.takeIf { it.isNotBlank() }
        }

        private suspend fun activeBilateralAccountId(): String? {
            val prefs = context.dataStore.data.first()
            if (prefs[SpotifySpDcKey].isNullOrBlank()) return null
            if (prefs[SpotifyBilateralSyncKey] == false) return null
            return prefs[SpotifyActiveAccountIdKey]?.takeIf { it.isNotBlank() }
        }

        private suspend fun hasPendingOutbound(accountId: String): Boolean =
            database.spotifySync.pendingLibraryOutbox(accountId).isNotEmpty() ||
                database.spotifySync.pendingPlaylistOutbox(accountId).isNotEmpty()

        private suspend fun readCursors(accountId: String): SpotifySyncCursors {
            val prefs = context.dataStore.data.first()
            val checkpointsRaw = prefs[stringPreferencesKey("spotify_sync_playlist_checkpoints_$accountId")].orEmpty()
            val checkpoints =
                if (checkpointsRaw.isBlank()) {
                    emptyMap()
                } else {
                    runCatching {
                        checkpointJson.decodeFromString(
                            MapSerializer(String.serializer(), SpotifyPlaylistCheckpoint.serializer()),
                            checkpointsRaw,
                        )
                    }.getOrDefault(emptyMap())
                }
            return SpotifySyncCursors(
                lastFullLikesSweepAt = prefs[longPreferencesKey("spotify_sync_likes_full_$accountId")] ?: 0L,
                lastLikesTotal = prefs[intPreferencesKey("spotify_sync_likes_total_$accountId")] ?: -1,
                lastLikesHeadDigest = prefs[stringPreferencesKey("spotify_sync_likes_head_$accountId")].orEmpty(),
                likedResumeOffset = prefs[intPreferencesKey("spotify_sync_likes_offset_$accountId")] ?: 0,
                activeLikesSweepSyncId = prefs[longPreferencesKey("spotify_sync_likes_sweep_id_$accountId")] ?: 0L,
                pendingLikesTotal = prefs[intPreferencesKey("spotify_sync_likes_pending_total_$accountId")] ?: -1,
                pendingLikesHeadDigest = prefs[stringPreferencesKey("spotify_sync_likes_pending_head_$accountId")].orEmpty(),
                retroactiveFusionDone = prefs[booleanPreferencesKey("spotify_sync_retro_fusion_$accountId")] == true,
                playlistCheckpoints = checkpoints,
                matcherVersion = prefs[intPreferencesKey("spotify_sync_matcher_version_$accountId")] ?: 0,
            )
        }

        private suspend fun writeCursors(accountId: String, cursors: SpotifySyncCursors) {
            val checkpointsEncoded =
                if (cursors.playlistCheckpoints.isEmpty()) {
                    ""
                } else {
                    runCatching {
                        checkpointJson.encodeToString(
                            MapSerializer(String.serializer(), SpotifyPlaylistCheckpoint.serializer()),
                            cursors.playlistCheckpoints,
                        )
                    }.getOrDefault("")
                }
            context.dataStore.edit { prefs ->
                prefs[longPreferencesKey("spotify_sync_likes_full_$accountId")] = cursors.lastFullLikesSweepAt
                prefs[intPreferencesKey("spotify_sync_likes_total_$accountId")] = cursors.lastLikesTotal
                prefs[stringPreferencesKey("spotify_sync_likes_head_$accountId")] = cursors.lastLikesHeadDigest
                prefs[intPreferencesKey("spotify_sync_likes_offset_$accountId")] = cursors.likedResumeOffset
                prefs[longPreferencesKey("spotify_sync_likes_sweep_id_$accountId")] = cursors.activeLikesSweepSyncId
                prefs[intPreferencesKey("spotify_sync_likes_pending_total_$accountId")] = cursors.pendingLikesTotal
                prefs[stringPreferencesKey("spotify_sync_likes_pending_head_$accountId")] = cursors.pendingLikesHeadDigest
                prefs[booleanPreferencesKey("spotify_sync_retro_fusion_$accountId")] = cursors.retroactiveFusionDone
                prefs[intPreferencesKey("spotify_sync_matcher_version_$accountId")] = cursors.matcherVersion
                val cpKey = stringPreferencesKey("spotify_sync_playlist_checkpoints_$accountId")
                if (checkpointsEncoded.isBlank()) prefs.remove(cpKey) else prefs[cpKey] = checkpointsEncoded
            }
        }

        private suspend fun clearDeltaCursors(accountId: String) {
            context.dataStore.edit { prefs ->
                prefs.remove(longPreferencesKey("spotify_sync_likes_full_$accountId"))
                prefs.remove(intPreferencesKey("spotify_sync_likes_total_$accountId"))
                prefs.remove(stringPreferencesKey("spotify_sync_likes_head_$accountId"))
                prefs.remove(intPreferencesKey("spotify_sync_likes_offset_$accountId"))
                prefs.remove(longPreferencesKey("spotify_sync_likes_sweep_id_$accountId"))
                prefs.remove(intPreferencesKey("spotify_sync_likes_pending_total_$accountId"))
                prefs.remove(stringPreferencesKey("spotify_sync_likes_pending_head_$accountId"))
                prefs.remove(stringPreferencesKey("spotify_sync_playlist_checkpoints_$accountId"))
            }
        }

        companion object {
            private const val TAG = "VibraSpotifySync"
            private const val FOREGROUND_MIN_INTERVAL_MS = 5 * 60 * 1_000L
            private const val OUTBOUND_DEBOUNCE_MS = 1_500L
            private const val PLAYLIST_SNAPSHOT = "playlist_snapshot"
            private val PlaylistsOffKey = booleanPreferencesKey("vibraSpotifyPlaylistsOff")
            private val checkpointJson =
                Json {
                    ignoreUnknownKeys = true
                    encodeDefaults = true
                }
        }
    }

/**
 * Active-account-scoped Spotify provenance lookup used by [moe.rukamori.archivetune.utils.SyncUtils]
 * across all 5 YTM sync methods so YTM pulls never wipe Spotify-owned songs, albums, artists, or fused playlists.
 */
internal suspend fun activeSpotifyProtectedLocalIds(
    context: Context,
    database: MusicDatabase,
    kind: String,
): Set<String> {
    val prefs = context.dataStore.data.first()
    if (prefs[SpotifySpDcKey].isNullOrBlank()) return emptySet()
    val accountId = prefs[SpotifyActiveAccountIdKey]?.takeIf { it.isNotBlank() } ?: return emptySet()
    val since = System.currentTimeMillis() - SpotifyOutboxDrainer.PROPAGATION_WINDOW_MS
    val fromRemote = database.spotifySync.activeRemoteLocalIds(accountId, kind)
    val fromOutbox = database.spotifySync.protectedDesiredLocalIds(accountId, kind, since)
    return (fromRemote + fromOutbox).toSet()
}

internal suspend fun activeSpotifyLinkedLocalPlaylistIds(
    context: Context,
    database: MusicDatabase,
): Set<String> {
    val prefs = context.dataStore.data.first()
    if (prefs[SpotifySpDcKey].isNullOrBlank()) return emptySet()
    val accountId = prefs[SpotifyActiveAccountIdKey]?.takeIf { it.isNotBlank() } ?: return emptySet()
    return database.spotifySync.activeLinkedLocalPlaylistIds(accountId).toSet()
}

/**
 * An imported playlist still exactly as the last import left it, and not synced to YouTube Music.
 * Without a [snapshot] nothing proves the import made it, so it is never considered untouched.
 */
internal fun isUntouchedImport(
    browseId: String?,
    songs: List<String>,
    snapshot: String?,
): Boolean = browseId == null && snapshot != null && playlistSnapshot(songs) == snapshot

private const val USER_OWNED_PLAYLIST = "user-owned"

/** Preserve user ownership across subsequent syncs, including adoption of an existing playlist by name. */
internal fun nextImportSnapshot(
    isNew: Boolean,
    wasMapped: Boolean,
    current: List<String>,
    incoming: List<String>,
    previous: String?,
): String =
    when {
        isNew -> playlistSnapshot(incoming)
        previous == USER_OWNED_PLAYLIST -> USER_OWNED_PLAYLIST
        previous != null && previous == playlistSnapshot(current) -> playlistSnapshot(mergeImportedPlaylist(incoming, current))
        previous == null && wasMapped && current == incoming -> playlistSnapshot(incoming)
        else -> USER_OWNED_PLAYLIST
    }

/** Digest of a playlist's songs in order: any addition, removal or reorder changes it. */
internal fun playlistSnapshot(songs: List<String>): String =
    MessageDigest.getInstance("SHA-256")
        .digest(songs.joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it) }

/** Additive ordering: Spotify order first, retained local content follows once. */
internal fun mergeImportedPlaylist(remote: List<String>, local: List<String>): List<String> = (remote + local).distinct()
