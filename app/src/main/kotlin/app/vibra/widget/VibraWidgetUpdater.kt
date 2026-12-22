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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Event-driven coordinator for both official VIBRA widgets (4x2 and 2x2).
 * - Zero polling / zero timers.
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
    ) {
        val appContext = context.applicationContext
        isServiceActive = true
        pendingServiceJob?.cancel()
        pendingServiceJob =
            scope.launch {
                delay(UPDATE_DEBOUNCE_MS)
                pushPlaybackSnapshot(
                    context = appContext,
                    mediaId = mediaId,
                    title = title.orEmpty(),
                    artist = artist.orEmpty(),
                    artworkUri = artworkUri,
                    fallbackArtworkUri = fallbackArtworkUri,
                    isPlaying = isPlaying,
                    hasTrack = hasTrack,
                )
            }
    }

    /**
     * Called when `MusicService.onDestroy()` runs so widgets never remain stuck showing "Playing".
     */
    fun onServiceDestroyed(context: Context) {
        val appContext = context.applicationContext
        isServiceActive = false
        pendingServiceJob?.cancel()
        scope.launch {
            renderMutex.withLock {
                if (!hasInstalledWidgets(appContext)) return@withLock
                val idleSnapshot = VibraWidgetSnapshot.Idle
                cachedSnapshot = idleSnapshot
                VibraWidgetStore.saveSnapshot(appContext, idleSnapshot)
                val config = VibraWidgetStore.getConfig(appContext)
                pushToAppWidgetManager(appContext, idleSnapshot, config, artworkBitmap = null)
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
    ) {
        val appContext = context.applicationContext
        renderMutex.withLock {
            val config = VibraWidgetStore.getConfig(appContext)
            val snapshot =
                if (isServiceActive) {
                    cachedSnapshot ?: VibraWidgetStore.getSnapshot(appContext)
                } else {
                    // Process was restarted/killed and MusicService is not running -> clean Noir Idle state.
                    VibraWidgetSnapshot.Idle
                }
            val artwork = if (snapshot.hasTrack) VibraWidgetArtworkLoader.decodeCachedPath(snapshot.artPath) else null
            pushToAppWidgetManager(
                context = appContext,
                snapshot = snapshot,
                config = config,
                artworkBitmap = artwork,
                specific4x2Ids = specific4x2Ids,
                specific2x2Ids = specific2x2Ids,
            )
        }
        if (specific4x2Ids == null && specific2x2Ids == null) {
            VibraQuickPicksWidgetUpdater.refreshWidgets(appContext)
        }
    }

    fun hasInstalledWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        val ids4x2 = manager.getAppWidgetIds(ComponentName(context, VibraWidget4x2Provider::class.java))
        if (ids4x2.isNotEmpty()) return true
        val ids2x2 = manager.getAppWidgetIds(ComponentName(context, VibraWidget2x2Provider::class.java))
        return ids2x2.isNotEmpty()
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
        context: Context,
        mediaId: String?,
        title: String,
        artist: String,
        artworkUri: Uri?,
        fallbackArtworkUri: Uri?,
        isPlaying: Boolean,
        hasTrack: Boolean,
    ) {
        renderMutex.withLock {
            if (!hasInstalledWidgets(context)) return@withLock

            val config = VibraWidgetStore.getConfig(context)
            if (!hasTrack) {
                val idle = VibraWidgetSnapshot.Idle
                cachedSnapshot = idle
                VibraWidgetStore.saveSnapshot(context, idle)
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
                    isPlaying = isPlaying,
                    hasTrack = true,
                    artPath = resolved.artPath,
                    palette = resolved.palette,
                )
            cachedSnapshot = snapshot
            VibraWidgetStore.saveSnapshot(context, snapshot)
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
    }
}
