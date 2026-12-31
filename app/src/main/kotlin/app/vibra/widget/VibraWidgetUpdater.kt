/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Event-driven coordinator for VIBRA player widgets. Only the 4x4 progress bar ticks while playing with the screen on.
 * - Caches artwork + extracted Palette per [VibraWidgetSnapshot.trackKey] so Play/Pause toggles
 *   never re-decode images or recompute Palette.
 * - Automatically reloads artwork & recomputes Palette whenever the app resolves a better cover
 *   for the currently playing track (SongCovers square art, Apple Music / Spotify HD enrichment).
 * - Skips all work when no VIBRA widget instance is placed on the launcher.
 */
object VibraWidgetUpdater {
    private const val UPDATE_DEBOUNCE_MS = 120L

    internal enum class ArtworkUpdateDecision {
        REUSE_CACHE,
        FETCH_NEW,
    }

    internal data class ResolvedArtworkResult<T>(
        val trackKey: String?,
        val artwork: T?,
        val artPath: String?,
        val palette: VibraWidgetPalette,
        val fetchedNewArtwork: Boolean,
    )

    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                Timber.tag("VibraWidget").w(throwable, "Widget update failed")
            }
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val renderMutex = Mutex()

    @Volatile
    var isServiceActive: Boolean = false
        private set

    @Volatile
    private var cachedSnapshot: VibraWidgetSnapshot? = null

    private var pendingServiceJob: Job? = null

    @Volatile
    private var progressJob: Job? = null

    internal fun stopProgress() {
        progressJob?.cancel()
        progressJob = null
    }

    fun onServiceStarted() {
        isServiceActive = true
    }

    /**
     * Schedules a debounced widget push from `MusicService` playback callbacks or async best-cover
     * upgrades. Safe to invoke from the main thread; all I/O and Palette work runs off-main.
     */
    fun schedulePlaybackUpdate(
        context: Context,
        mediaId: String?,
        title: String?,
        artist: String?,
        artworkUri: Uri?,
        isPlaying: Boolean,
        hasTrack: Boolean,
        fallbackArtworkUri: Uri? = null,
        player: androidx.media3.common.Player? = null,
        artistIds: List<String> = emptyList(),
        preserveLastTrack: Boolean = false,
    ) {
        val appContext = context.applicationContext
        isServiceActive = true
        stopProgress()
        pendingServiceJob?.cancel()
        pendingServiceJob =
            scope.launch {
                delay(UPDATE_DEBOUNCE_MS)
                if (!hasInstalledWidgets(appContext)) return@launch
                val queueIds = if (hasTrack) QueueWidget.ids(appContext) else intArrayOf()
                val capturedQueue =
                    if (player != null && hasTrack) {
                        withContext(Dispatchers.Main.immediate) { QueueWidget.capture(player) }
                    } else {
                        null
                    }
                val queue = capturedQueue ?: WidgetQueue()
                pushPlaybackSnapshot(
                    queue = queue,
                    persistQueue = capturedQueue != null,
                    context = appContext,
                    mediaId = mediaId,
                    title = title.orEmpty(),
                    artist = artist.orEmpty(),
                    artistIds = artistIds,
                    artworkUri = artworkUri,
                    fallbackArtworkUri = fallbackArtworkUri,
                    isPlaying = isPlaying,
                    hasTrack = hasTrack,
                    preserveLastTrack = preserveLastTrack,
                )
                if (queueIds.isNotEmpty() && queue.upcoming.isNotEmpty()) {
                    val loaded = QueueWidget.loadCovers(appContext, queue)
                    if (loaded.covers != QueueWidget.current.covers) {
                        renderMutex.withLock {
                            QueueWidget.current = loaded
                            val snapshot = cachedSnapshot ?: return@withLock
                            pushToAppWidgetManager(
                                appContext, snapshot, VibraWidgetStore.getConfig(appContext),
                                VibraWidgetArtworkLoader.decodeCachedPath(snapshot.artPath), intArrayOf(), intArrayOf(),
                            )
                        }
                    }
                }
                if (isPlaying && player != null && queueIds.isNotEmpty()) {
                    progressJob = launch { QueueWidget.followProgress(appContext, player, queueIds) }
                }
            }
    }

    /**
     * Called when `MusicService.onDestroy()` runs. Keeps the last played track and queue paused
     * for instant resumption when [preserveLastTrack] is true, and resets to Idle otherwise.
     */
    fun onServiceDestroyed(
        context: Context,
        preserveLastTrack: Boolean = true,
    ) {
        val appContext = context.applicationContext
        isServiceActive = false
        stopProgress()
        pendingServiceJob?.cancel()
        scope.launch {
            renderMutex.withLock {
                if (!preserveLastTrack) {
                    QueueWidget.current = WidgetQueue()
                    val idleSnapshot = VibraWidgetSnapshot.Idle
                    cachedSnapshot = idleSnapshot
                    VibraWidgetStore.clearPlaybackState(appContext)
                    if (hasInstalledWidgets(appContext)) {
                        val config = VibraWidgetStore.getConfig(appContext)
                        pushToAppWidgetManager(appContext, idleSnapshot, config, artworkBitmap = null)
                    }
                    return@withLock
                }

                val current = cachedSnapshot ?: VibraWidgetStore.getSnapshot(appContext)
                val pausedSnapshot = if (current.hasTrack) current.copy(isPlaying = false) else VibraWidgetSnapshot.Idle
                cachedSnapshot = pausedSnapshot
                val currentQueue =
                    if (pausedSnapshot.hasTrack) {
                        QueueWidget.current.takeIf { it.upcoming.isNotEmpty() || it.restart != null }
                            ?: VibraWidgetStore.getQueue(appContext)
                    } else {
                        WidgetQueue()
                    }
                QueueWidget.current = currentQueue
                VibraWidgetStore.savePlaybackState(appContext, pausedSnapshot, currentQueue)
                if (!hasInstalledWidgets(appContext)) return@withLock
                val config = VibraWidgetStore.getConfig(appContext)
                val artwork =
                    if (pausedSnapshot.hasTrack) VibraWidgetArtworkLoader.decodeCachedPath(pausedSnapshot.artPath) else null
                pushToAppWidgetManager(appContext, pausedSnapshot, config, artworkBitmap = artwork)
            }
        }
    }

    /** Clears persisted last-track and queue state (explicit clear queue, logout, or backup restore). */
    fun clearPersistedPlayback(context: Context) {
        val appContext = context.applicationContext
        stopProgress()
        pendingServiceJob?.cancel()
        scope.launch {
            clearPersistedPlaybackNow(appContext)
        }
    }

    /** Suspend variant for callers that must flush the wipe before exiting the process (e.g. backup restore). */
    suspend fun clearPersistedPlaybackNow(context: Context) {
        val appContext = context.applicationContext
        stopProgress()
        pendingServiceJob?.cancel()
        renderMutex.withLock {
            QueueWidget.current = WidgetQueue()
            cachedSnapshot = VibraWidgetSnapshot.Idle
            VibraWidgetStore.clearPlaybackState(appContext)
            if (!hasInstalledWidgets(appContext)) return@withLock
            val config = VibraWidgetStore.getConfig(appContext)
            pushToAppWidgetManager(appContext, VibraWidgetSnapshot.Idle, config, artworkBitmap = null)
        }
    }

    /**
     * Filters persisted dormant widget state when an artist is blocked while `MusicService` is
     * stopped. When `MusicService` is active, its blocked-artist collector handles live pruning.
     */
    fun onBlockedArtistsChanged(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            if (isServiceActive) return@launch
            val entryPoint =
                runCatching {
                    EntryPointAccessors.fromApplication(
                        appContext,
                        VibraQuickPicksWidgetEntryPoint::class.java,
                    )
                }.getOrNull() ?: return@launch
            val database = entryPoint.musicDatabase()
            val blockedIds =
                runCatching { database.getBlockedArtistIds().toSet() }.getOrDefault(emptySet())
            val blockedNames =
                runCatching { database.algo.blockedArtistNames().mapTo(HashSet()) { it.name } }
                    .getOrDefault(emptySet())
            if (blockedIds.isEmpty() && blockedNames.isEmpty()) return@launch

            renderMutex.withLock {
                if (isServiceActive) return@withLock
                val storedSnapshot = cachedSnapshot ?: VibraWidgetStore.getSnapshot(appContext)
                if (!storedSnapshot.hasTrack) return@withLock
                val storedQueue =
                    QueueWidget.current.takeIf { it.upcoming.isNotEmpty() || it.restart != null }
                        ?: VibraWidgetStore.getQueue(appContext)
                val (filteredSnapshot, filteredQueue) =
                    filterPersistedStateForBlockedArtists(
                        snapshot = storedSnapshot,
                        queue = storedQueue,
                        blockedArtistIds = blockedIds,
                        blockedArtistNames = blockedNames,
                    )
                if (filteredSnapshot == storedSnapshot && filteredQueue == storedQueue) return@withLock

                cachedSnapshot = filteredSnapshot
                QueueWidget.current = filteredQueue
                if (filteredSnapshot.hasTrack) {
                    VibraWidgetStore.savePlaybackState(appContext, filteredSnapshot, filteredQueue)
                } else {
                    VibraWidgetStore.clearPlaybackState(appContext)
                }
                if (!hasInstalledWidgets(appContext)) return@withLock
                val config = VibraWidgetStore.getConfig(appContext)
                val artwork =
                    if (filteredSnapshot.hasTrack) {
                        VibraWidgetArtworkLoader.decodeCachedPath(filteredSnapshot.artPath)
                    } else {
                        null
                    }
                pushToAppWidgetManager(appContext, filteredSnapshot, config, artworkBitmap = artwork)
            }
        }
    }

    /**
     * Immediately re-renders all active widget instances (e.g. after config change in
     * `VibraWidgetConfigActivity` or launcher `onUpdate` / `onAppWidgetOptionsChanged`).
     */
    suspend fun refreshAllWidgets(
        context: Context,
        specific4x2Ids: IntArray? = null,
        specific2x2Ids: IntArray? = null,
        specific4x4Ids: IntArray? = null,
    ) {
        val appContext = context.applicationContext
        renderMutex.withLock {
            val config = VibraWidgetStore.getConfig(appContext)
            val stored = cachedSnapshot ?: VibraWidgetStore.getSnapshot(appContext)
            val snapshot =
                when {
                    !stored.hasTrack -> VibraWidgetSnapshot.Idle
                    isServiceActive -> stored
                    else -> stored.copy(isPlaying = false)
                }
            if (snapshot.hasTrack && QueueWidget.current.upcoming.isEmpty() && QueueWidget.current.restart == null) {
                val restoredQueue = VibraWidgetStore.getQueue(appContext)
                val shouldHydrate4x4 =
                    (specific4x4Ids == null && QueueWidget.ids(appContext).isNotEmpty()) ||
                        (specific4x4Ids != null && specific4x4Ids.isNotEmpty())
                QueueWidget.current =
                    if (shouldHydrate4x4 && restoredQueue.upcoming.isNotEmpty()) {
                        QueueWidget.loadCovers(appContext, restoredQueue, cacheOnly = !isServiceActive)
                    } else {
                        restoredQueue
                    }
            } else if (!snapshot.hasTrack) {
                QueueWidget.current = WidgetQueue()
            }
            val artwork = if (snapshot.hasTrack) VibraWidgetArtworkLoader.decodeCachedPath(snapshot.artPath) else null
            pushToAppWidgetManager(
                context = appContext,
                snapshot = snapshot,
                config = config,
                artworkBitmap = artwork,
                specific4x2Ids = specific4x2Ids,
                specific2x2Ids = specific2x2Ids,
                specific4x4Ids = specific4x4Ids ?: if (specific4x2Ids != null || specific2x2Ids != null) intArrayOf() else null,
            )
        }
        if (specific4x2Ids == null && specific2x2Ids == null && specific4x4Ids == null) {
            VibraQuickPicksWidgetUpdater.refreshWidgets(appContext)
        }
    }

    internal fun filterPersistedStateForBlockedArtists(
        snapshot: VibraWidgetSnapshot,
        queue: WidgetQueue,
        blockedArtistIds: Set<String>,
        blockedArtistNames: Set<String>,
    ): Pair<VibraWidgetSnapshot, WidgetQueue> {
        if (!snapshot.hasTrack || (blockedArtistIds.isEmpty() && blockedArtistNames.isEmpty())) {
            return snapshot to queue
        }
        val normalizedNames = VibraQuickPicksSelector.normalizeBlockedArtistNames(blockedArtistNames)

        fun isBlocked(artistIds: List<String>, artistLine: String): Boolean {
            if (blockedArtistIds.isNotEmpty() && artistIds.any { it in blockedArtistIds }) return true
            return VibraQuickPicksSelector.isArtistNameBlocked(artistLine, normalizedNames)
        }

        val currentBlocked = isBlocked(snapshot.artistIds, snapshot.artist)
        val keptUpcoming = queue.upcoming.filterNot { isBlocked(it.artistIds, it.artist) }
        val keptRestart = queue.restart?.takeUnless { isBlocked(it.artistIds, it.artist) }
        val removedUpcomingCount = queue.upcoming.size - keptUpcoming.size

        if (!currentBlocked) {
            val updatedQueue =
                queue.copy(
                    upcoming = keptUpcoming,
                    restart = keptRestart,
                    total = (queue.total - removedUpcomingCount).coerceAtLeast(keptUpcoming.size),
                    covers = queue.covers.filterKeys { url -> keptUpcoming.any { it.artwork == url } },
                )
            return snapshot to updatedQueue
        }

        val promoted = keptUpcoming.firstOrNull() ?: keptRestart
        if (promoted == null) {
            return VibraWidgetSnapshot.Idle to WidgetQueue()
        }
        val remainingUpcoming = if (keptUpcoming.isNotEmpty()) keptUpcoming.drop(1) else emptyList()
        val promotedSnapshot =
            VibraWidgetSnapshot(
                trackKey = VibraWidgetSnapshot.buildTrackKey(promoted.id, promoted.artwork),
                title = promoted.title,
                artist = promoted.artist,
                artistIds = promoted.artistIds,
                isPlaying = false,
                hasTrack = true,
                artPath = null,
                palette = VibraWidgetPalette.Default,
            )
        val promotedQueue =
            WidgetQueue(
                upcoming = remainingUpcoming,
                restart = if (remainingUpcoming.isEmpty()) promoted else null,
                progress = 0,
                total = (queue.total - removedUpcomingCount - 1).coerceAtLeast(remainingUpcoming.size),
                covers = queue.covers.filterKeys { url -> remainingUpcoming.any { it.artwork == url } },
            )
        return promotedSnapshot to promotedQueue
    }

    fun hasInstalledWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        val ids4x2 = manager.getAppWidgetIds(ComponentName(context, VibraWidget4x2Provider::class.java))
        if (ids4x2.isNotEmpty()) return true
        val ids2x2 = manager.getAppWidgetIds(ComponentName(context, VibraWidget2x2Provider::class.java))
        return ids2x2.isNotEmpty() || QueueWidget.ids(context).isNotEmpty()
    }

    internal fun decideArtworkUpdate(
        previous: VibraWidgetSnapshot,
        incomingTrackKey: String?,
        hasValidCachedBitmap: Boolean,
    ): ArtworkUpdateDecision =
        if (
            hasValidCachedBitmap &&
            VibraWidgetLayoutSpec.shouldReuseCachedArtworkAndPalette(
                cachedTrackKey = previous.trackKey,
                incomingTrackKey = incomingTrackKey,
            )
        ) {
            ArtworkUpdateDecision.REUSE_CACHE
        } else {
            ArtworkUpdateDecision.FETCH_NEW
        }

    internal fun shouldPreservePreviousArtworkOnLoadFailure(
        previous: VibraWidgetSnapshot,
        incomingMediaId: String?,
        hasValidCachedBitmap: Boolean,
    ): Boolean {
        if (!previous.hasTrack || !hasValidCachedBitmap) return false
        val normalizedIncomingId = incomingMediaId?.trim().orEmpty()
        if (normalizedIncomingId.isEmpty()) return false
        return VibraWidgetSnapshot.extractMediaId(previous.trackKey) == normalizedIncomingId
    }

    /**
     * Pure coordinator for artwork reuse vs best-cover upgrade + Palette re-extraction.
     * Kept generic over bitmap type [T] so the complete state machine is unit-testable on JVM.
     */
    internal suspend fun <T : Any> resolveArtworkUpdate(
        previous: VibraWidgetSnapshot,
        previousArtwork: T?,
        mediaId: String?,
        candidateUrls: List<String>,
        loader: suspend (String) -> Triple<T, String, String>?,
        paletteExtractor: (T) -> VibraWidgetPalette,
    ): ResolvedArtworkResult<T> {
        val distinctCandidates = candidateUrls.map(String::trim).filter(String::isNotEmpty).distinct()
        val primaryTrackKey = VibraWidgetSnapshot.buildTrackKey(mediaId, distinctCandidates.firstOrNull())
        val hasValidPrevious = previousArtwork != null

        if (decideArtworkUpdate(previous, primaryTrackKey, hasValidPrevious) == ArtworkUpdateDecision.REUSE_CACHE) {
            return ResolvedArtworkResult(
                trackKey = primaryTrackKey,
                artwork = previousArtwork,
                artPath = previous.artPath,
                palette = previous.palette,
                fetchedNewArtwork = false,
            )
        }

        for (candidate in distinctCandidates) {
            val loaded = loader(candidate)
            if (loaded != null) {
                val (bitmap, cachePath, resolvedUrl) = loaded
                return ResolvedArtworkResult(
                    trackKey = VibraWidgetSnapshot.buildTrackKey(mediaId, resolvedUrl),
                    artwork = bitmap,
                    artPath = cachePath,
                    palette = paletteExtractor(bitmap),
                    fetchedNewArtwork = true,
                )
            }
        }

        if (shouldPreservePreviousArtworkOnLoadFailure(previous, mediaId, hasValidPrevious)) {
            return ResolvedArtworkResult(
                trackKey = previous.trackKey,
                artwork = previousArtwork,
                artPath = previous.artPath,
                palette = previous.palette,
                fetchedNewArtwork = false,
            )
        }

        return ResolvedArtworkResult(
            trackKey = primaryTrackKey,
            artwork = null,
            artPath = null,
            palette = VibraWidgetPalette.Default,
            fetchedNewArtwork = false,
        )
    }

    private suspend fun pushPlaybackSnapshot(
        queue: WidgetQueue,
        persistQueue: Boolean,
        context: Context,
        mediaId: String?,
        title: String,
        artist: String,
        artistIds: List<String>,
        artworkUri: Uri?,
        fallbackArtworkUri: Uri?,
        isPlaying: Boolean,
        hasTrack: Boolean,
        preserveLastTrack: Boolean,
    ) {
        renderMutex.withLock {
            if (!hasInstalledWidgets(context)) return@withLock

            val config = VibraWidgetStore.getConfig(context)
            if (!hasTrack) {
                if (preserveLastTrack) {
                    val previous = cachedSnapshot ?: VibraWidgetStore.getSnapshot(context)
                    if (previous.hasTrack) {
                        val paused = previous.copy(isPlaying = false)
                        cachedSnapshot = paused
                        VibraWidgetStore.saveSnapshot(context, paused)
                        val artwork = VibraWidgetArtworkLoader.decodeCachedPath(paused.artPath)
                        pushToAppWidgetManager(context, paused, config, artworkBitmap = artwork)
                        return@withLock
                    }
                }
                QueueWidget.current = WidgetQueue()
                val idle = VibraWidgetSnapshot.Idle
                cachedSnapshot = idle
                VibraWidgetStore.clearPlaybackState(context)
                pushToAppWidgetManager(context, idle, config, artworkBitmap = null)
                return@withLock
            }

            val previous = cachedSnapshot ?: VibraWidgetStore.getSnapshot(context)
            val previousBitmap =
                if (previous.hasTrack) {
                    VibraWidgetArtworkLoader.decodeCachedPath(previous.artPath)
                } else {
                    null
                }

            val candidateUris = listOfNotNull(artworkUri, fallbackArtworkUri).distinct()
            val resolved =
                resolveArtworkUpdate(
                    previous = previous,
                    previousArtwork = previousBitmap,
                    mediaId = mediaId,
                    candidateUrls = candidateUris.map(Uri::toString),
                    loader = { urlString ->
                        val uri = candidateUris.firstOrNull { it.toString() == urlString } ?: Uri.parse(urlString)
                        VibraWidgetArtworkLoader.loadForUri(context, uri)?.let { loaded ->
                            Triple(
                                loaded.bitmap,
                                loaded.cacheFilePath,
                                (loaded.resolvedUri ?: uri).toString(),
                            )
                        }
                    },
                    paletteExtractor = VibraWidgetPaletteExtractor::extract,
                )

            val snapshot =
                VibraWidgetSnapshot(
                    trackKey = resolved.trackKey,
                    title = title,
                    artist = artist,
                    artistIds = artistIds,
                    isPlaying = isPlaying,
                    hasTrack = true,
                    artPath = resolved.artPath,
                    palette = resolved.palette,
                )
            val urls = queue.upcoming.mapNotNull { it.artwork }.toSet()
            QueueWidget.current = queue.copy(covers = QueueWidget.current.covers.filterKeys { it in urls })
            cachedSnapshot = snapshot
            VibraWidgetStore.savePlaybackState(context, snapshot, if (persistQueue) queue else null)
            pushToAppWidgetManager(context, snapshot, config, resolved.artwork)
        }
    }

    private fun pushToAppWidgetManager(
        context: Context,
        snapshot: VibraWidgetSnapshot,
        config: VibraWidgetConfig,
        artworkBitmap: Bitmap?,
        specific4x2Ids: IntArray? = null,
        specific2x2Ids: IntArray? = null,
        specific4x4Ids: IntArray? = null,
    ) {
        val manager = AppWidgetManager.getInstance(context) ?: return

        val ids4x2 =
            specific4x2Ids
                ?: manager.getAppWidgetIds(ComponentName(context, VibraWidget4x2Provider::class.java))
        for (id in ids4x2) {
            val options = manager.getAppWidgetOptions(id)
            val views = VibraWidgetRenderer.build4x2(context, snapshot, config, artworkBitmap, options)
            manager.updateAppWidget(id, views)
        }

        val ids2x2 =
            specific2x2Ids
                ?: manager.getAppWidgetIds(ComponentName(context, VibraWidget2x2Provider::class.java))
        for (id in ids2x2) {
            val options = manager.getAppWidgetOptions(id)
            val views2x2 = VibraWidgetRenderer.build2x2(context, snapshot, artworkBitmap, options)
            manager.updateAppWidget(id, views2x2)
        }

        for (id in specific4x4Ids ?: QueueWidget.ids(context)) {
            val views = VibraWidgetRenderer.build4x2(
                context, snapshot, config, artworkBitmap, manager.getAppWidgetOptions(id), id, QueueWidget.current,
            )
            manager.updateAppWidget(id, views)
            if (android.os.Build.VERSION.SDK_INT < 31) {
                @Suppress("DEPRECATION")
                manager.notifyAppWidgetViewDataChanged(id, R.id.widget_queue)
            }
        }
    }
}
