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
import java.util.concurrent.atomic.AtomicReference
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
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

    private val homeUpdateJob = AtomicReference<Job?>(null)
    private val playbackUpdateJob = AtomicReference<Job?>(null)
    private val blockedArtistsUpdateJob = AtomicReference<Job?>(null)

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
        if (remoteSongs.isEmpty() && localSongs.isEmpty()) return
        val appContext = context.applicationContext
        val remoteSnapshot = if (remoteSongs.isEmpty()) emptyList() else remoteSongs.toList()
        val localSnapshot = if (localSongs.isEmpty()) emptyList() else localSongs.toList()
        val nextJob =
            scope.launch(Dispatchers.IO) {
                val candidates =
                    buildList(remoteSnapshot.size + localSnapshot.size) {
                        if (remoteSnapshot.isNotEmpty()) {
                            addAll(VibraQuickPicksRepository.candidatesFromSongItems(remoteSnapshot))
                        }
                        if (localSnapshot.isNotEmpty()) {
                            addAll(VibraQuickPicksRepository.candidatesFromSongs(localSnapshot))
                        }
                    }
                if (candidates.isEmpty()) return@launch
                // Vibra: keep the latest candidates even before a widget exists so a widget added
                // later does not start from an empty Home pool.
                ensureActive()
                lastHomeCandidates = candidates
                if (!hasInstalledWidgets(appContext)) return@launch
                delay(HOME_SYNC_DEBOUNCE_MS)
                refreshWidgets(
                    context = appContext,
                    forceReloadPool = true,
                    rotate = false,
                )
            }
        homeUpdateJob.getAndSet(nextJob)?.cancel()
    }

    /**
     * Called when an artist is blocked or unblocked so the Quick Picks speed-dial widget and its
     * persisted offline snapshot immediately drop newly blocked artists without waiting for the
     * 15-minute cooldown.
     */
    fun onBlockedArtistsChanged(context: Context) {
        val appContext = context.applicationContext
        val nextJob =
            scope.launch(Dispatchers.IO) {
                cachedSnapshot = null
                if (hasInstalledWidgets(appContext)) {
                    refreshWidgets(
                        context = appContext,
                        forceReloadPool = true,
                        rotate = false,
                    )
                } else {
                    renderMutex.withLock {
                        cachedSnapshot = null
                        val stored = VibraQuickPicksStore.getSnapshot(appContext)
                        if (stored.items.isNotEmpty()) {
                            val now = System.currentTimeMillis()
                            val refreshed =
                                VibraQuickPicksRepository.loadQuickPickPool(
                                    context = appContext,
                                    externalHomeCandidates = lastHomeCandidates,
                                    previousSnapshot = stored,
                                    nowMs = now,
                                )
                            val updated = stored.copy(items = refreshed, updatedAtMs = now)
                            cachedSnapshot = updated
                            VibraQuickPicksStore.saveSnapshot(appContext, updated)
                        }
                    }
                }
            }
        blockedArtistsUpdateJob.getAndSet(nextJob)?.cancel()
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
        val nextJob =
            scope.launch(Dispatchers.IO) {
                if (!hasInstalledWidgets(appContext)) return@launch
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
        playbackUpdateJob.getAndSet(nextJob)?.cancel()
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
    ) = withContext(Dispatchers.IO) {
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
                snapshot =
                    snapshot.copy(
                        items = freshItems,
                        updatedAtMs = now,
                    )
            }

            if (rotate && snapshot.items.isNotEmpty()) {
                snapshot = snapshot.copy(rotationOffset = snapshot.rotationOffset + 1)
            }

            if (hasOverrideActiveMediaId) {
                snapshot = snapshot.copy(activeMediaId = overrideActiveMediaId)
            }

            val optionsById = targetIds.associateWith { id -> manager.getAppWidgetOptions(id) }

            // Compute the union of visible items across every targeted widget and SizeF variant so
            // multi-size widgets rotated with different page strides never render empty placeholders.
            val visibleSlotCounts = LinkedHashSet<Int>()
            for (options in optionsById.values) {
                visibleSlotCounts.addAll(VibraQuickPicksWidgetRenderer.slotCountsForOptions(appContext, options))
            }

            val visibleItems =
                collectVisibleItemsForSlotCounts(
                    pool = snapshot.items,
                    slotCounts = visibleSlotCounts,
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
                val options = optionsById[id]
                val views =
                    VibraQuickPicksWidgetRenderer.build(
                        context = appContext,
                        snapshot = finalSnapshot,
                        config = config,
                        artworksBySongId = bitmapsBySongId,
                        options = options,
                    )
                runCatching {
                    manager.updateAppWidget(id, views)
                }.onFailure { error ->
                    Timber.tag("VibraWidget").w(
                        error,
                        "QuickPicks updateAppWidget failed for widgetId=%d; retrying compact fallback",
                        id,
                    )
                    runCatching {
                        val fallbackViews =
                            VibraQuickPicksWidgetRenderer.buildSafeFallback(
                                context = appContext,
                                snapshot = finalSnapshot,
                                config = config,
                                artworksBySongId = bitmapsBySongId,
                                options = options,
                            )
                        manager.updateAppWidget(id, fallbackViews)
                    }.onFailure { fallbackError ->
                        Timber.tag("VibraWidget").e(
                            fallbackError,
                            "QuickPicks fallback updateAppWidget failed for widgetId=%d",
                            id,
                        )
                    }
                }
            }
        }
    }

    internal fun collectVisibleItemsForSlotCounts(
        pool: List<QuickPickWidgetItem>,
        slotCounts: Collection<Int>,
        rotationOffset: Int,
    ): List<QuickPickWidgetItem> {
        if (pool.isEmpty()) return emptyList()
        val effectiveSlotCounts =
            slotCounts.filter { it > 0 }.ifEmpty { listOf(QuickPicksLayoutTier.GRID_3X3.slotCount) }
        val uniqueBySongId = LinkedHashMap<String, QuickPickWidgetItem>()
        for (slotCount in effectiveSlotCounts) {
            val page =
                VibraQuickPicksSelector.selectVisiblePage(
                    pool = pool,
                    slotCount = slotCount,
                    rotationOffset = rotationOffset,
                )
            for (item in page) {
                if (item.songId !in uniqueBySongId) {
                    uniqueBySongId[item.songId] = item
                }
            }
        }
        return uniqueBySongId.values.toList()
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
