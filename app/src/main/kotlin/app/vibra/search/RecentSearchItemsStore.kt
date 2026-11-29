/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import app.vibra.ui.components.MediaCardKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** Lightweight process-wide store for recently opened search media items. */
class RecentSearchItemsStore private constructor(
    private val prefs: SharedPreferences,
) {
    private val _items = MutableStateFlow(RecentSearchMediaCodec.decode(prefs.getString(KEY_ITEMS, null)))
    val items: StateFlow<List<RecentSearchMediaItem>> = _items.asStateFlow()

    fun record(item: RecentSearchMediaItem) {
        val updated = RecentSearchMediaCodec.upsert(_items.value, item)
        persist(updated)
    }

    fun remove(item: RecentSearchMediaItem) {
        val updated = RecentSearchMediaCodec.remove(_items.value, item.kind, item.id)
        persist(updated)
    }

    fun clearAll(): List<RecentSearchMediaItem> {
        val snapshot = _items.value
        persist(emptyList())
        return snapshot
    }

    fun restore(snapshot: List<RecentSearchMediaItem>) {
        persist(snapshot)
    }

    private fun persist(list: List<RecentSearchMediaItem>) {
        _items.value = list
        prefs.edit { putString(KEY_ITEMS, RecentSearchMediaCodec.encode(list)) }
    }

    companion object {
        private const val PREFS_NAME = "vibra_recent_search_items"
        private const val KEY_ITEMS = "items_json"

        @Volatile
        private var instance: RecentSearchItemsStore? = null

        fun get(context: Context): RecentSearchItemsStore =
            instance ?: synchronized(this) {
                instance ?: RecentSearchItemsStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                ).also { instance = it }
            }
    }
}
