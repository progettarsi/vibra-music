/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import app.vibra.ui.components.MediaCardKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * Recently opened media item recorded from Search (Artist, Song, Album, Playlist).
 * Stored independently from Room's text-only `search_history` table so zero DB migration is needed.
 */
@Immutable
data class RecentSearchMediaItem(
    val id: String,
    val kind: MediaCardKind,
    val title: String,
    val detail: String,
    val thumbnailUrl: String?,
    val playlistId: String? = null,
    val timestampMs: Long = 0L,
)

/**
 * Pure JSON codec for [RecentSearchMediaItem] lists, isolated for JVM unit testing.
 */
object RecentSearchMediaCodec {
    private const val MAX_ITEMS = 8

    fun encode(items: List<RecentSearchMediaItem>): String {
        val array = JSONArray()
        items.take(MAX_ITEMS).forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("kind", item.kind.name)
                    .put("title", item.title)
                    .put("detail", item.detail)
                    .put("thumb", item.thumbnailUrl.orEmpty())
                    .put("playlistId", item.playlistId.orEmpty())
                    .put("ts", item.timestampMs),
            )
        }
        return array.toString()
    }

    fun decode(raw: String?): List<RecentSearchMediaItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val title = obj.optString("title").takeIf { it.isNotBlank() } ?: continue
                    val kind =
                        runCatching { MediaCardKind.valueOf(obj.optString("kind")) }
                            .getOrNull() ?: continue
                    val thumb = obj.optString("thumb").takeIf { it.isNotBlank() }
                    val playlistId = obj.optString("playlistId").takeIf { it.isNotBlank() }
                    add(
                        RecentSearchMediaItem(
                            id = id,
                            kind = kind,
                            title = title,
                            detail = obj.optString("detail"),
                            thumbnailUrl = thumb,
                            playlistId = playlistId,
                            timestampMs = obj.optLong("ts", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun upsert(
        current: List<RecentSearchMediaItem>,
        incoming: RecentSearchMediaItem,
        maxItems: Int = MAX_ITEMS,
    ): List<RecentSearchMediaItem> {
        val filtered = current.filterNot { it.kind == incoming.kind && it.id == incoming.id }
        return (listOf(incoming) + filtered).take(maxItems)
    }

    fun remove(
        current: List<RecentSearchMediaItem>,
        kind: MediaCardKind,
        id: String,
    ): List<RecentSearchMediaItem> = current.filterNot { it.kind == kind && it.id == id }
}

/** Converts a supported [YTItem] into a persisted [RecentSearchMediaItem], or null for unsupported types. */
fun YTItem.toRecentSearchMediaItem(nowMs: Long = System.currentTimeMillis()): RecentSearchMediaItem? =
    when (this) {
        is ArtistItem ->
            RecentSearchMediaItem(
                id = id,
                kind = MediaCardKind.Artist,
                title = title,
                detail = "",
                thumbnailUrl = thumbnail,
                timestampMs = nowMs,
            )

        is SongItem ->
            RecentSearchMediaItem(
                id = id,
                kind = MediaCardKind.Song,
                title = title,
                detail = artists.joinToString { it.name },
                thumbnailUrl = thumbnail,
                timestampMs = nowMs,
            )

        is AlbumItem ->
            RecentSearchMediaItem(
                id = browseId,
                kind = MediaCardKind.Album,
                title = title,
                detail = artists?.joinToString { it.name }.orEmpty(),
                thumbnailUrl = thumbnail,
                playlistId = playlistId,
                timestampMs = nowMs,
            )

        is PlaylistItem ->
            RecentSearchMediaItem(
                id = id,
                kind = MediaCardKind.Playlist,
                title = title,
                detail = author?.name ?: songCountText.orEmpty(),
                thumbnailUrl = thumbnail,
                timestampMs = nowMs,
            )

        else -> null
    }

/**
 * Lightweight process-wide store for recently opened search media items.
 *
 * Performs zero disk I/O on the Main Thread: initial [SharedPreferences] read and subsequent JSON
 * persistence run serially on [Dispatchers.IO]. Any [record], [remove], [clearAll], or [restore]
 * invoked before the initial disk read finishes is queued and replayed over the loaded list so
 * stale disk data can never resurrect cleared items or drop newly recorded items.
 */
class RecentSearchItemsStore internal constructor(
    private val loadItems: suspend () -> List<RecentSearchMediaItem>,
    private val saveItems: suspend (List<RecentSearchMediaItem>) -> Unit,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private sealed interface PendingOp {
        data class Upsert(val item: RecentSearchMediaItem) : PendingOp

        data class Remove(val kind: MediaCardKind, val id: String) : PendingOp

        data class Replace(val items: List<RecentSearchMediaItem>) : PendingOp
    }

    private val stateLock = Any()
    private val pendingOps = mutableListOf<PendingOp>()
    private var diskLoaded = false
    private val saveChannel = Channel<Unit>(Channel.CONFLATED)
    private val _items = MutableStateFlow<List<RecentSearchMediaItem>>(emptyList())
    val items: StateFlow<List<RecentSearchMediaItem>> = _items.asStateFlow()

    init {
        scope.launch {
            val loaded =
                try {
                    loadItems()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    emptyList()
                }
            val itemsToPersist: List<RecentSearchMediaItem>? =
                synchronized(stateLock) {
                    var merged = loaded
                    val hadPendingOps = pendingOps.isNotEmpty()
                    for (op in pendingOps) {
                        merged =
                            when (op) {
                                is PendingOp.Upsert -> RecentSearchMediaCodec.upsert(merged, op.item)
                                is PendingOp.Remove -> RecentSearchMediaCodec.remove(merged, op.kind, op.id)
                                is PendingOp.Replace -> op.items
                            }
                    }
                    pendingOps.clear()
                    diskLoaded = true
                    _items.value = merged
                    if (hadPendingOps) merged else null
                }
            if (itemsToPersist != null) {
                try {
                    saveItems(itemsToPersist)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    // Best-effort persistence; next mutation retries with latest snapshot.
                }
            }
            for (trigger in saveChannel) {
                val snapshot = synchronized(stateLock) { _items.value }
                try {
                    saveItems(snapshot)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    // Keep the IO persistence loop alive across transient storage failures.
                }
            }
        }
    }

    fun record(item: RecentSearchMediaItem) {
        val shouldScheduleSave: Boolean =
            synchronized(stateLock) {
                _items.value = RecentSearchMediaCodec.upsert(_items.value, item)
                if (!diskLoaded) {
                    pendingOps += PendingOp.Upsert(item)
                    false
                } else {
                    true
                }
            }
        if (shouldScheduleSave) saveChannel.trySend(Unit)
    }

    fun remove(item: RecentSearchMediaItem) {
        val shouldScheduleSave: Boolean =
            synchronized(stateLock) {
                _items.value = RecentSearchMediaCodec.remove(_items.value, item.kind, item.id)
                if (!diskLoaded) {
                    pendingOps += PendingOp.Remove(item.kind, item.id)
                    false
                } else {
                    true
                }
            }
        if (shouldScheduleSave) saveChannel.trySend(Unit)
    }

    fun clearAll(): List<RecentSearchMediaItem> {
        val (snapshot, shouldScheduleSave) =
            synchronized(stateLock) {
                val previous = _items.value
                _items.value = emptyList()
                if (!diskLoaded) {
                    pendingOps.clear()
                    pendingOps += PendingOp.Replace(emptyList())
                    previous to false
                } else {
                    previous to true
                }
            }
        if (shouldScheduleSave) saveChannel.trySend(Unit)
        return snapshot
    }

    fun restore(snapshot: List<RecentSearchMediaItem>) {
        val shouldScheduleSave: Boolean =
            synchronized(stateLock) {
                _items.value = snapshot
                if (!diskLoaded) {
                    pendingOps.clear()
                    pendingOps += PendingOp.Replace(snapshot)
                    false
                } else {
                    true
                }
            }
        if (shouldScheduleSave) saveChannel.trySend(Unit)
    }

    companion object {
        private const val PREFS_NAME = "vibra_recent_search_items"
        private const val KEY_ITEMS = "items_json"

        @Volatile
        private var instance: RecentSearchItemsStore? = null

        fun get(context: Context): RecentSearchItemsStore =
            instance ?: synchronized(this) {
                instance ?: run {
                    val appContext = context.applicationContext
                    val prefsLazy =
                        lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
                            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        }
                    RecentSearchItemsStore(
                        loadItems = { RecentSearchMediaCodec.decode(prefsLazy.value.getString(KEY_ITEMS, null)) },
                        saveItems = { list -> prefsLazy.value.edit { putString(KEY_ITEMS, RecentSearchMediaCodec.encode(list)) } },
                    ).also { instance = it }
                }
            }
    }
}
