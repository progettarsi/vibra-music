/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persistent 2-level disk cache for positive hits and negative misses (24-72h TTL), stored in a
 * dedicated versioned JSON file in cacheDir so it never touches the shared `settings` DataStore.
 */
interface CanvasPersistentStore {
    fun loadAll(nowMs: Long): Map<String, PersistedCanvasEntry>

    fun put(key: String, entry: PersistedCanvasEntry)

    fun remove(key: String)

    fun clear()
}

@Serializable
data class PersistedCanvasEntry(
    val hit: Boolean,
    val url: String? = null,
    val fallbackUrl: String? = null,
    val portraitUrl: String? = null,
    val portraitFallbackUrl: String? = null,
    val source: String? = null,
    val format: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val storedAtMs: Long,
    val ttlMs: Long,
    val withAlbum: Boolean = false,
) {
    fun isExpired(nowMs: Long): Boolean = nowMs - storedAtMs > ttlMs

    fun toArtwork(mediaId: String): CanvasArtwork? {
        if (!hit || url.isNullOrBlank()) return null
        val parsedSource = runCatching { source?.let(CanvasSource::valueOf) }.getOrNull() ?: return null
        val parsedFormat =
            runCatching { format?.let(CanvasFormat::valueOf) }.getOrNull()
                ?: if (portraitUrl != null) CanvasFormat.APPLE_TALL else CanvasFormat.APPLE_SQUARE
        return CanvasArtwork(
            mediaId = mediaId,
            url = url,
            fallbackUrl = fallbackUrl,
            source = parsedSource,
            title = title,
            artist = artist,
            album = album,
            portraitUrl = portraitUrl,
            portraitFallbackUrl = portraitFallbackUrl,
            format = parsedFormat,
        )
    }

    companion object {
        fun fromHit(
            artwork: CanvasArtwork,
            storedAtMs: Long,
            ttlMs: Long,
            withAlbum: Boolean,
        ): PersistedCanvasEntry =
            PersistedCanvasEntry(
                hit = true,
                url = artwork.url,
                fallbackUrl = artwork.fallbackUrl,
                portraitUrl = artwork.portraitUrl,
                portraitFallbackUrl = artwork.portraitFallbackUrl,
                source = artwork.source.name,
                format = artwork.format.name,
                title = artwork.title,
                artist = artwork.artist,
                album = artwork.album,
                storedAtMs = storedAtMs,
                ttlMs = ttlMs,
                withAlbum = withAlbum,
            )

        fun fromMiss(
            storedAtMs: Long,
            ttlMs: Long,
            withAlbum: Boolean,
        ): PersistedCanvasEntry =
            PersistedCanvasEntry(
                hit = false,
                storedAtMs = storedAtMs,
                ttlMs = ttlMs,
                withAlbum = withAlbum,
            )
    }
}

@Serializable
private data class PersistedCanvasEnvelope(
    val schemaVersion: Int = 0,
    val entries: Map<String, PersistedCanvasEntry> = emptyMap(),
)

/**
 * Atomic file-backed LRU cache. All disk I/O runs only when invoked from background IO threads.
 */
class FileCanvasPersistentStore(
    private val file: File,
    private val maxEntries: Int = 512,
    private val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
) : CanvasPersistentStore {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mirror =
        object : LinkedHashMap<String, PersistedCanvasEntry>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PersistedCanvasEntry>) =
                size > maxEntries
        }
    private var loaded = false

    override fun loadAll(nowMs: Long): Map<String, PersistedCanvasEntry> =
        synchronized(lock) {
            ensureLoadedLocked(nowMs)
            LinkedHashMap(mirror)
        }

    override fun put(key: String, entry: PersistedCanvasEntry) {
        synchronized(lock) {
            ensureLoadedLocked(entry.storedAtMs)
            mirror[key] = entry
            flushLocked()
        }
    }

    override fun remove(key: String) {
        synchronized(lock) {
            if (mirror.remove(key) != null) {
                flushLocked()
            }
        }
    }

    override fun clear() {
        synchronized(lock) {
            mirror.clear()
            loaded = true
            runCatching { if (file.exists()) file.delete() }
        }
    }

    private fun ensureLoadedLocked(nowMs: Long) {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        val envelope =
            runCatching {
                json.decodeFromString<PersistedCanvasEnvelope>(file.readText(Charsets.UTF_8))
            }.getOrNull() ?: return
        if (envelope.schemaVersion != schemaVersion) {
            // Provider pipeline changed: automatically invalidate stale negative/positive entries.
            runCatching { file.delete() }
            return
        }
        envelope.entries.forEach { (k, v) ->
            if (!v.isExpired(nowMs)) {
                mirror[k] = v
            }
        }
    }

    private fun flushLocked() {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            val payload = json.encodeToString(PersistedCanvasEnvelope(schemaVersion = schemaVersion, entries = LinkedHashMap(mirror)))
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}

internal const val CURRENT_SCHEMA_VERSION = 2
