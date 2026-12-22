/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.cache

import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistSong
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import javax.inject.Inject
import javax.inject.Singleton

/** Result of a synchronous frame-0 cache lookup on [DetailPageCache]. */
sealed interface CacheLookup<out T> {
    data object Miss : CacheLookup<Nothing>

    data class HitFresh<T>(
        val value: T,
        val cachedAtMs: Long,
    ) : CacheLookup<T>

    data class HitStale<T>(
        val value: T,
        val cachedAtMs: Long,
    ) : CacheLookup<T>

    fun valueOrNull(): T? =
        when (this) {
            is HitFresh -> value
            is HitStale -> value
            Miss -> null
        }
}

data class CachedAlbumDetail(
    val albumId: String,
    val albumWithSongs: AlbumWithSongs,
    val playlistId: String = "",
    val otherVersions: List<AlbumItem> = emptyList(),
    val isHybrid: Boolean = false,
    val hideVideoSnapshot: Boolean = false,
)

data class CachedArtistDetail(
    val artistId: String,
    val artistPage: ArtistPage,
    val popularTrackDurations: Map<String, Int> = emptyMap(),
    val hybridAlbums: List<AlbumItem> = emptyList(),
    val hideExplicitSnapshot: Boolean = false,
    val hideVideoSnapshot: Boolean = false,
)

data class CachedOnlinePlaylistDetail(
    val playlistId: String,
    val playlist: PlaylistItem,
    val songs: List<SongItem>,
    val rawSongs: List<SongItem> = songs,
    val continuation: String? = null,
    val viewCounts: Map<String, Int> = emptyMap(),
    val hideVideoSnapshot: Boolean = false,
)

data class CachedLocalPlaylistDetail(
    val playlistId: String,
    val playlist: Playlist,
    val songs: List<PlaylistSong>,
)

data class CachedSpotifyPlaylistDetail(
    val playlistId: String,
    val playlist: SpotifyPlaylist,
    val tracks: List<SpotifyTrack>,
)

/**
 * Shared thread-safe in-memory LRU cache for Album, Artist, and Playlist detail pages.
 *
 * Designed specifically for **0 ms synchronous `peek*()` calls inside ViewModel constructors**
 * so closing and reopening a detail screen renders complete data at frame 0 with zero skeleton
 * flash and zero redundant network calls within [ttlMs]. Entries past [ttlMs] return
 * [CacheLookup.HitStale] so ViewModels can apply Stale-While-Revalidate (SWR) silently.
 */
@Singleton
class DetailPageCache internal constructor(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val clock: () -> Long,
) {
    @Inject
    constructor() : this(
        maxEntries = DEFAULT_MAX_ENTRIES,
        ttlMs = DEFAULT_TTL_MS,
        clock = System::currentTimeMillis,
    )

    private data class Entry(
        val payload: Any,
        val cachedAtMs: Long,
        val ttlOverrideMs: Long? = null,
    )

    private val lock = Any()
    private val lru =
        object : LinkedHashMap<String, Entry>(maxEntries + 2, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
                size > maxEntries
        }

    // ── Album ────────────────────────────────────────────────────────────

    fun peekAlbum(albumId: String): CacheLookup<CachedAlbumDetail> =
        peek(albumKey(albumId))

    fun putAlbum(detail: CachedAlbumDetail, ttlOverrideMs: Long? = null) =
        put(albumKey(detail.albumId), detail, ttlOverrideMs)

    fun invalidateAlbum(albumId: String) = remove(albumKey(albumId))

    // ── Artist ───────────────────────────────────────────────────────────

    fun peekArtist(artistId: String): CacheLookup<CachedArtistDetail> =
        peek(artistKey(artistId))

    fun putArtist(detail: CachedArtistDetail, ttlOverrideMs: Long? = null) =
        put(artistKey(detail.artistId), detail, ttlOverrideMs)

    fun updateArtistIfPresent(
        artistId: String,
        transform: (CachedArtistDetail) -> CachedArtistDetail,
    ) {
        val key = artistKey(artistId)
        synchronized(lock) {
            val current = lru[key] ?: return
            val typed = current.payload as? CachedArtistDetail ?: return
            lru[key] = current.copy(payload = transform(typed))
        }
    }

    fun invalidateArtist(artistId: String) = remove(artistKey(artistId))

    // ── Online Playlist ──────────────────────────────────────────────────

    fun peekOnlinePlaylist(playlistId: String): CacheLookup<CachedOnlinePlaylistDetail> =
        peek(onlinePlaylistKey(playlistId))

    fun putOnlinePlaylist(detail: CachedOnlinePlaylistDetail, ttlOverrideMs: Long? = null) =
        put(onlinePlaylistKey(detail.playlistId), detail, ttlOverrideMs)

    fun updateOnlinePlaylistIfPresent(
        playlistId: String,
        transform: (CachedOnlinePlaylistDetail) -> CachedOnlinePlaylistDetail,
    ) {
        val key = onlinePlaylistKey(playlistId)
        synchronized(lock) {
            val current = lru[key] ?: return
            val typed = current.payload as? CachedOnlinePlaylistDetail ?: return
            lru[key] = current.copy(payload = transform(typed))
        }
    }

    fun invalidateOnlinePlaylist(playlistId: String) = remove(onlinePlaylistKey(playlistId))

    // ── Local Playlist ───────────────────────────────────────────────────

    fun peekLocalPlaylist(playlistId: String): CacheLookup<CachedLocalPlaylistDetail> =
        peek(localPlaylistKey(playlistId))

    fun putLocalPlaylist(detail: CachedLocalPlaylistDetail) =
        put(localPlaylistKey(detail.playlistId), detail, ttlOverrideMs = LOCAL_PLAYLIST_TTL_MS)

    fun invalidateLocalPlaylist(playlistId: String) = remove(localPlaylistKey(playlistId))

    // ── Spotify Playlist ─────────────────────────────────────────────────

    fun peekSpotifyPlaylist(playlistId: String): CacheLookup<CachedSpotifyPlaylistDetail> =
        peek(spotifyPlaylistKey(playlistId))

    fun putSpotifyPlaylist(detail: CachedSpotifyPlaylistDetail, ttlOverrideMs: Long? = null) =
        put(spotifyPlaylistKey(detail.playlistId), detail, ttlOverrideMs)

    fun invalidateSpotifyPlaylist(playlistId: String) = remove(spotifyPlaylistKey(playlistId))

    // ── Maintenance ──────────────────────────────────────────────────────

    fun size(): Int = synchronized(lock) { lru.size }

    /** Reduces cache footprint under memory pressure while keeping the most recently visited pages. */
    fun trim(keepMostRecent: Int = 10) {
        synchronized(lock) {
            val target = keepMostRecent.coerceAtLeast(0)
            if (lru.size <= target) return
            val toDrop = lru.size - target
            val iter = lru.entries.iterator()
            var removed = 0
            while (iter.hasNext() && removed < toDrop) {
                iter.next()
                iter.remove()
                removed++
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            lru.clear()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> peek(key: String): CacheLookup<T> {
        val now = clock()
        val entry = synchronized(lock) { lru[key] } ?: return CacheLookup.Miss
        val typed = entry.payload as? T ?: return CacheLookup.Miss
        val effectiveTtl = entry.ttlOverrideMs ?: ttlMs
        val ageMs = now - entry.cachedAtMs
        return if (ageMs in 0..effectiveTtl) {
            CacheLookup.HitFresh(typed, entry.cachedAtMs)
        } else {
            CacheLookup.HitStale(typed, entry.cachedAtMs)
        }
    }

    private fun put(
        key: String,
        payload: Any,
        ttlOverrideMs: Long? = null,
    ) {
        val now = clock()
        synchronized(lock) {
            lru[key] = Entry(payload = payload, cachedAtMs = now, ttlOverrideMs = ttlOverrideMs)
        }
    }

    private fun remove(key: String) {
        synchronized(lock) {
            lru.remove(key)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 40
        const val DEFAULT_TTL_MS = 10L * 60L * 1000L // 10 minutes
        private const val LOCAL_PLAYLIST_TTL_MS = 30L * 60L * 1000L

        private fun albumKey(id: String) = "album:$id"
        private fun artistKey(id: String) = "artist:$id"
        private fun onlinePlaylistKey(id: String) = "online_playlist:$id"
        private fun localPlaylistKey(id: String) = "local_playlist:$id"
        private fun spotifyPlaylistKey(id: String) = "spotify_playlist:$id"
    }
}
