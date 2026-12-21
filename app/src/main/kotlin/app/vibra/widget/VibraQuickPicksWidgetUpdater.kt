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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.models.SongItem
import timber.log.Timber

/**
 * Event-driven coordinator for the adaptive Quick Picks home screen widget.
 * - Zero polling / zero timers.
 * - Persists picks & artwork cache paths in `vibra_widget` DataStore so the widget works offline
 *   and with MusicService stopped.
 * - Automatically updates when Home Quick Picks change, when listening history/active track
 *   changes, when the user taps Refresh on the widget, or when widget surface config changes.
 * - Skips all work when no Quick Picks widget instance is placed on the launcher.
 */
object VibraQuickPicksWidgetUpdater {
    private const val HOME_SYNC_DEBOUNCE_MS = 350L
    private const val PLAYBACK_SYNC_DEBOUNCE_MS = 450L
    private const val AUTO_POOL_REFRESH_COOLDOWN_MS = 15L * 60L * 1_000L
    private const val ARTWORK_LOAD_CONCURRENCY = 4

    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                Timber.tag("VibraWidget").w(throwable, "QuickPicks widget update failed")
            }
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val renderMutex = Mutex()

    @Volatile
    private var cachedSnapshot: QuickPicksWidgetSnapshot? = null

    @Volatile
    private var lastHomeCandidates: List<QuickPickCandidate> = emptyList()

    private var homeUpdateJob: Job? = null
    private var playbackUpdateJob: Job? = null

    fun hasInstalledWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return manager
            .getAppWidgetIds(ComponentName(context, VibraQuickPicksWidgetProvider::class.java))
            .isNotEmpty()
    }

    /**
     * Called from `HomeViewModel` when remote or local Quick Picks update.
     * Debounced off-main-thread; complete no-op if no Quick Picks widget is installed.
     */
    fun onHomeQuickPicksUpdated(
        context: Context,
        remoteSongs: List<SongItem> = emptyList(),
        localSongs: List<Song> = emptyList(),
    ) {
        val appContext = context.applicationContext
        val candidates =
            buildList(remoteSongs.size + localSongs.size) {
                if (remoteSongs.isNotEmpty()) addAll(VibraQuickPicksRepository.candidatesFromSongItems(remoteSongs))
                if (localSongs.isNotEmpty()) addAll(VibraQuickPicksRepository.candidatesFromSongs(localSongs))
            }
        if (candidates.isEmpty()) return
        lastHomeCandidates = candidates

        if (!hasInstalledWidgets(appContext)) return
        homeUpdateJob?.cancel()
        homeUpdateJob =
            scope.launch {
                delay(HOME_SYNC_DEBOUNCE_MS)
                refreshWidgets(
                    context = appContext,
                    forceReloadPool = true,
                    rotate = false,
                )
            }
    }

    /**
     * Called from `MusicService` when the active track changes so the speed dial can highlight
     * the currently playing tile and periodically fold new listens into the Quick Picks pool.
     */
    fun onPlaybackTrackChanged(
        context: Context,
        activeMediaId: String?,
    ) {
        val appContext = context.applicationContext
        if (!hasInstalledWidgets(appContext)) return
        playbackUpdateJob?.cancel()
        playbackUpdateJob =
            scope.launch {
                delay(PLAYBACK_SYNC_DEBOUNCE_MS)
                val current = cachedSnapshot ?: VibraQuickPicksStore.getSnapshot(appContext)
                val now = System.currentTimeMillis()
                val poolStale =
                    current.items.isEmpty() ||
                        (now - current.updatedAtMs) >= AUTO_POOL_REFRESH_COOLDOWN_MS
                val activeChanged = current.activeMediaId != activeMediaId
                val visibleHasEither =
                    activeChanged &&
                        current.items.any {
                            it.songId == activeMediaId || it.songId == current.activeMediaId
                        }
                if (!poolStale && !visibleHasEither) {
                    if (activeChanged) {
                        val updated = current.copy(activeMediaId = activeMediaId)
                        cachedSnapshot = updated
                        VibraQuickPicksStore.saveSnapshot(appContext, updated)
                    }
                    return@launch
                }
                refreshWidgets(
                    context = appContext,
                    forceReloadPool = poolStale,
                    rotate = false,
                    overrideActiveMediaId = activeMediaId,
                    hasOverrideActiveMediaId = true,
                )
            }
    }

    /**
     * Triggered when the user taps the Refresh button directly on the Quick Picks widget.
     */
    fun requestUserRotateRefresh(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            refreshWidgets(
                context = appContext,
                forceReloadPool = true,
                rotate = true,
            )
        }
    }

    /**
     * Refreshes all (or specific) Quick Picks widget instances.
     * Safe to call from `AppWidgetProvider.onUpdate`, `onAppWidgetOptionsChanged`, or config changes.
     */
    suspend fun refreshWidgets(
        context: Context,
        specificIds: IntArray? = null,
        forceReloadPool: Boolean = false,
        rotate: Boolean = false,
        overrideActiveMediaId: String? = null,
        hasOverrideActiveMediaId: Boolean = false,
    ) {
        val appContext = context.applicationContext
        renderMutex.withLock {
            val manager = AppWidgetManager.getInstance(appContext) ?: return@withLock
            val targetIds =
                specificIds
                    ?: manager.getAppWidgetIds(ComponentName(appContext, VibraQuickPicksWidgetProvider::class.java))
            if (targetIds.isEmpty()) return@withLock

            val config = VibraWidgetStore.getConfig(appContext)
            var snapshot = cachedSnapshot ?: VibraQuickPicksStore.getSnapshot(appContext)
            val now = System.currentTimeMillis()

            val shouldReload =
                forceReloadPool ||
                    snapshot.items.isEmpty() ||
                    (now - snapshot.updatedAtMs) >= AUTO_POOL_REFRESH_COOLDOWN_MS

            if (shouldReload) {
                val freshItems =
                    VibraQuickPicksRepository.loadQuickPickPool(
                        context = appContext,
                        externalHomeCandidates = lastHomeCandidates,
                        previousSnapshot = snapshot,
                        nowMs = now,
                    )
                if (freshItems.isNotEmpty() || snapshot.items.isEmpty()) {
                    snapshot =
                        snapshot.copy(
                            items = freshItems,
                            updatedAtMs = now,
                        )
                }
            }

            if (rotate && snapshot.items.isNotEmpty()) {
                snapshot = snapshot.copy(rotationOffset = snapshot.rotationOffset + 1)
            }

            if (hasOverrideActiveMediaId) {
                snapshot = snapshot.copy(activeMediaId = overrideActiveMediaId)
            }

            // Compute the union of visible items across all targeted widget instances so we only
            // fetch/decode bitmaps for tiles actually shown on screen.
            val maxVisibleSlots =
                targetIds.maxOfOrNull { id ->
                    val options = manager.getAppWidgetOptions(id)
                    VibraQuickPicksWidgetRenderer.maxSlotCountForOptions(appContext, options)
                } ?: QuickPicksLayoutTier.GRID_3X3.slotCount

            val visibleItems =
                VibraQuickPicksSelector.selectVisiblePage(
                    pool = snapshot.items,
                    slotCount = maxVisibleSlots,
                    rotationOffset = snapshot.rotationOffset,
                )

            val (bitmapsBySongId, updatedCachePaths) = loadVisibleArtworks(appContext, visibleItems)

            val updatedItems =
                if (updatedCachePaths.isEmpty()) {
                    snapshot.items
                } else {
                    snapshot.items.map { item ->
                        val newPath = updatedCachePaths[item.songId]
                        if (newPath != null && newPath != item.artCachePath) {
                            item.copy(artCachePath = newPath)
                        } else {
                            item
                        }
                    }
                }

            val leadBitmap = visibleItems.firstOrNull()?.let { bitmapsBySongId[it.songId] }
            val resolvedPalette =
                if (leadBitmap != null && !leadBitmap.isRecycled) {
                    VibraWidgetPaletteExtractor.extract(leadBitmap)
                } else {
                    snapshot.palette
                }

            val finalSnapshot =
                snapshot.copy(
                    items = updatedItems,
                    accentColor = resolvedPalette.accentColor,
                    onAccentColor = resolvedPalette.onAccentColor,
                    dynamicBgColor = resolvedPalette.dynamicBgColor,
                    dynamicBorderColor = resolvedPalette.dynamicBorderColor,
                )

            cachedSnapshot = finalSnapshot
            VibraQuickPicksStore.saveSnapshot(appContext, finalSnapshot)

            for (id in targetIds) {
                val options = manager.getAppWidgetOptions(id)
                val views =
                    VibraQuickPicksWidgetRenderer.build(
                        context = appContext,
                        snapshot = finalSnapshot,
                        config = config,
                        artworksBySongId = bitmapsBySongId,
                        options = options,
                    )
                manager.updateAppWidget(id, views)
            }
        }
    }

    private suspend fun loadVisibleArtworks(
        context: Context,
        items: List<QuickPickWidgetItem>,
    ): Pair<Map<String, Bitmap>, Map<String, String>> =
        coroutineScope {
            val semaphore = Semaphore(ARTWORK_LOAD_CONCURRENCY)
            val results =
                items.map { item ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val cached = VibraWidgetArtworkLoader.decodeCachedPath(item.artCachePath)
                            if (cached != null) {
                                return@withPermit Triple(item.songId, cached, item.artCachePath)
                            }
                            val candidateUris =
                                item.candidateArtworkUrls().mapNotNull { raw ->
                                    runCatching { Uri.parse(raw) }.getOrNull()
                                }
                            if (candidateUris.isEmpty()) {
                                return@withPermit Triple(item.songId, null, item.artCachePath)
                            }
                            val loaded = VibraWidgetArtworkLoader.loadBestForUris(context, candidateUris)
                            Triple(item.songId, loaded?.bitmap, loaded?.cacheFilePath ?: item.artCachePath)
                        }
                    }
                }.awaitAll()

            val bitmaps = HashMap<String, Bitmap>(results.size)
            val cachePaths = HashMap<String, String>(results.size)
            for ((songId, bmp, path) in results) {
                if (bmp != null && !bmp.isRecycled) {
                    bitmaps[songId] = bmp
                }
                if (!path.isNullOrBlank()) {
                    cachePaths[songId] = path
                }
            }
            bitmaps to cachePaths
        }
}
