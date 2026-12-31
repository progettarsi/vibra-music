/* Vibra (2026) — Queue widget. GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */

package app.vibra.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import kotlinx.serialization.Serializable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.models.resolvedArtistLine
import java.util.concurrent.atomic.AtomicReference

@Serializable
internal data class QueueEntry(
    val index: Int,
    val id: String,
    val title: String,
    val artist: String,
    val seconds: Int,
    val artwork: String?,
    val artistIds: List<String> = emptyList(),
)

internal data class WidgetQueue(
    val upcoming: List<QueueEntry> = emptyList(),
    val restart: QueueEntry? = null,
    val progress: Int = 0,
    val total: Int = 0,
    val covers: Map<String, Bitmap> = emptyMap(),
)

internal object QueueWidget {
    const val ACTION = "app.vibra.widget.SELECT_QUEUE_ITEM"
    const val INDEX = "queue_index"
    const val ID = "queue_media_id"
    const val LIMIT = 12

    // A launcher can reconnect to the legacy adapter independently of the provider.
    private val currentRef = AtomicReference(WidgetQueue())
    var current: WidgetQueue
        get() = currentRef.get()
        set(value) {
            currentRef.set(value)
        }

    fun ids(context: Context): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, VibraWidget4x4Provider::class.java))

    fun upcomingIndices(current: Int, count: Int, next: (Int) -> Int): List<Int> {
        if (current !in 0 until count) return emptyList()
        val result = mutableListOf<Int>()
        var index = current
        while (result.size < LIMIT) {
            index = next(index)
            if (index !in 0 until count || index == current || index in result) break
            result.add(index)
        }
        return result
    }

    fun progress(positionMs: Long, durationMs: Long): Int =
        if (durationMs <= 0) 0 else (positionMs.coerceIn(0, durationMs).toDouble() / durationMs * 1000).toInt()

    // A partial update keeps the collection and artwork out of the progress payload.
    suspend fun followProgress(context: Context, player: Player, widgetIds: IntArray) {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        val manager = AppWidgetManager.getInstance(context)
        callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    trySend(power.isInteractive)
                }
            }
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            trySend(power.isInteractive)
            awaitClose { context.unregisterReceiver(receiver) }
        }.distinctUntilChanged().collectLatest { interactive ->
            while (interactive) {
                val value = withContext(Dispatchers.Main.immediate) {
                    if (player.isPlaying) progress(player.currentPosition, player.duration) else null
                } ?: return@collectLatest
                var updated = false
                while (true) {
                    val snapshot = currentRef.get()
                    if (value == snapshot.progress) break
                    if (currentRef.compareAndSet(snapshot, snapshot.copy(progress = value))) {
                        updated = true
                        break
                    }
                }
                if (updated) {
                    val patch = RemoteViews(context.packageName, R.layout.vibra_widget_4x4)
                    patch.setProgressBar(R.id.widget_progress, 1000, value, false)
                    manager.partiallyUpdateAppWidget(widgetIds, patch)
                }
                delay(5000L)
            }
        }
    }

    fun capture(player: Player): WidgetQueue {
        val timeline = player.currentTimeline
        val currentIndex = player.currentMediaItemIndex
        if (currentIndex !in 0 until timeline.windowCount) return WidgetQueue()
        val shuffle = player.shuffleModeEnabled
        val indices = upcomingIndices(currentIndex, timeline.windowCount) {
            timeline.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, shuffle)
        }
        fun entry(index: Int): QueueEntry {
            val item = player.getMediaItemAt(index)
            val meta = item.metadata
            return QueueEntry(
                index = index,
                id = item.mediaId,
                title = meta?.title ?: item.mediaMetadata.title?.toString().orEmpty(),
                artist = meta?.resolvedArtistLine() ?: item.mediaMetadata.artist?.toString().orEmpty(),
                seconds = meta?.duration ?: -1,
                artwork = meta?.thumbnailUrl ?: item.mediaMetadata.artworkUri?.toString(),
                artistIds = meta?.artists?.mapNotNull { it.id?.trim()?.takeIf(String::isNotEmpty) }.orEmpty(),
            )
        }
        val duration = player.duration
        val total = if (shuffle) {
            var remaining = indices.size
            if (remaining == LIMIT) {
                val nextAfterLast = timeline.getNextWindowIndex(indices.last(), Player.REPEAT_MODE_OFF, true)
                if (nextAfterLast in 0 until timeline.windowCount && nextAfterLast != currentIndex && nextAfterLast !in indices) {
                    remaining = LIMIT + 1
                }
            }
            remaining
        } else {
            (timeline.windowCount - currentIndex - 1).coerceAtLeast(0)
        }
        return WidgetQueue(
            upcoming = indices.map(::entry),
            restart = if (indices.isEmpty()) entry(timeline.getFirstWindowIndex(shuffle)) else null,
            progress = progress(player.currentPosition, duration),
            total = total,
        )
    }

    fun select(player: Player, index: Int, id: String?): Boolean {
        val live = capture(player)
        val exact =
            live.upcoming.find { it.index == index && it.id == id }
                ?: live.restart?.takeIf { it.index == index && it.id == id }
        val normalizedId = id?.trim()?.takeIf(String::isNotEmpty)
        val resolvedIndex =
            exact?.index
                ?: normalizedId?.let { mediaId ->
                    live.upcoming.find { it.id == mediaId }?.index
                        ?: live.restart?.takeIf { it.id == mediaId }?.index
                        ?: (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == mediaId }
                }
                ?: return false
        player.seekToDefaultPosition(resolvedIndex)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        return true
    }

    suspend fun loadCovers(context: Context, queue: WidgetQueue, cacheOnly: Boolean = false): WidgetQueue = coroutineScope {
        val permits = Semaphore(3)
        val loader = SingletonImageLoader.get(context)
        val covers = queue.upcoming.mapNotNull { it.artwork }.distinct().map { url ->
            async {
                val bitmap = current.covers[url] ?: permits.withPermit {
                    try {
                        val request = ImageRequest.Builder(context).data(url).size(96).scale(Scale.FILL)
                            .allowHardware(false)
                            .networkCachePolicy(if (cacheOnly) CachePolicy.DISABLED else CachePolicy.ENABLED)
                            .build()
                        withTimeoutOrNull(1100) {
                            (loader.execute(request) as? SuccessResult)?.image?.toBitmap()?.let {
                                VibraWidgetRenderer.renderCoverBitmap(it, 36, 8, 96)
                            }
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        null
                    }
                }
                bitmap?.let { url to it }
            }
        }.awaitAll().filterNotNull().toMap()
        queue.copy(covers = covers)
    }

    fun spec(width: Int, height: Int): Widget4x2LayoutSpec {
        val w = width.takeIf { it > 0 } ?: 348
        val h = height.takeIf { it > 0 } ?: 398
        val wide = w >= 510
        val compact = !wide && (w < 314 || h < 325)
        val base = VibraWidgetLayoutSpec.resolve4x2(w, if (compact) 130 else 164)
        // Reserve the entire control row plus rounding slack at fractional display densities.
        val controls = if (compact) 118 else 142
        val available = w - base.paddingDp - base.paddingEndDp - base.coverToColumnGapDp - controls - 3
        val cover = when {
            wide -> minOf(w / 3, h - 164).coerceIn(80, 240)
            compact -> minOf(available, h * 31 / 100).coerceIn(80, 116)
            else -> minOf(available, h / 3).coerceIn(92, 148)
        }
        // Keep complete 48dp rows when a small reduction in artwork height is enough.
        val queueSpace = h - base.paddingDp * 2 - 44 - cover - 2 // independent dp rounding in the host
        val shortfall = (48 - queueSpace.mod(48)) % 48
        val fitted = if (!wide && shortfall <= 16) (cover - shortfall).coerceAtLeast(80) else cover
        return base.copy(widthDp = w, heightDp = h, coverSizeDp = fitted)
    }

    private fun selection(entry: QueueEntry) = Intent().putExtra(INDEX, entry.index).putExtra(ID, entry.id)

    fun row(context: Context, item: QueueEntry, queue: WidgetQueue): RemoteViews =
        RemoteViews(context.packageName, R.layout.vibra_widget_queue_row).apply {
            setTextViewText(R.id.widget_queue_title, item.title.take(200))
            setTextViewText(R.id.widget_queue_artist, item.artist.take(200))
            val duration = item.seconds.takeIf { it > 0 }?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" }
            setTextViewText(R.id.widget_queue_duration, duration.orEmpty())
            val bitmap = queue.covers[item.artwork]
            if (bitmap != null) setImageViewBitmap(R.id.widget_queue_cover, bitmap)
            else setImageViewResource(R.id.widget_queue_cover, R.drawable.ic_vibra_wave_logo)
            setOnClickFillInIntent(R.id.widget_queue_row, selection(item))
        }

    @Suppress("DEPRECATION")
    fun bind(context: Context, views: RemoteViews, widgetId: Int, queue: WidgetQueue) {
        val action = Intent(context, VibraWidgetActionReceiver::class.java).setAction(ACTION)
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val template = PendingIntent.getBroadcast(context, widgetId, action, mutable or PendingIntent.FLAG_UPDATE_CURRENT)
        views.setPendingIntentTemplate(R.id.widget_queue, template)
        views.setProgressBar(R.id.widget_progress, 1000, queue.progress, false)
        val count = queue.total
        val label = when {
            count == 0 -> ""
            count > LIMIT -> "$LIMIT+"
            else -> context.resources.getQuantityString(R.plurals.vibra_widget_queue_count, count, count)
        }
        views.setTextViewText(R.id.widget_queue_count, label)
        val empty = queue.upcoming.isEmpty()
        views.setViewVisibility(R.id.widget_queue, if (empty) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_queue_empty, if (empty) View.VISIBLE else View.GONE)
        val restart = queue.restart
        views.setTextViewText(R.id.widget_queue_empty, context.getString(
            if (restart != null) R.string.vibra_widget_queue_restart else R.string.vibra_widget_queue_empty,
        ))
        val replay = restart?.let {
            PendingIntent.getBroadcast(
                context, widgetId, Intent(action).setData(Uri.parse("vibra-widget:restart/$widgetId")).putExtras(selection(it)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        views.setOnClickPendingIntent(R.id.widget_queue_empty, replay)
        if (Build.VERSION.SDK_INT >= 31) {
            val items = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1)
            queue.upcoming.forEach { items.addItem(it.index.toLong(), row(context, it, queue)) }
            views.setRemoteAdapter(R.id.widget_queue, items.build())
        } else {
            val intent = Intent(context, QueueWidgetService::class.java).setData(Uri.parse("vibra-widget:list/$widgetId"))
            views.setRemoteAdapter(R.id.widget_queue, intent)
        }
    }
}

@Suppress("DEPRECATION")
class QueueWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = object : RemoteViewsFactory {
        private var queue = WidgetQueue()
        override fun onCreate() = onDataSetChanged()
        override fun onDataSetChanged() { queue = QueueWidget.current }
        override fun onDestroy() { queue = WidgetQueue() }
        override fun getCount() = queue.upcoming.size
        override fun getViewAt(position: Int) = queue.upcoming.getOrNull(position)?.let { QueueWidget.row(applicationContext, it, queue) }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
    }
}
