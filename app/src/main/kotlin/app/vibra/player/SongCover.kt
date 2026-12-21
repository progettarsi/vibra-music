/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.player

import app.vibra.metadata.MetadataEnrichmentRegistry
import app.vibra.metadata.MetadataNormalization
import java.text.Normalizer
import java.util.LinkedHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy
import moe.rukamori.archivetune.ui.utils.resize

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  A MUSIC VIDEO'S OWN SONG COVER
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  A music video's picture is a frame of the video (often 16:9, sometimes with bars). Its
 *  song usually exists on YouTube Music as a track with the album's square cover: that cover
 *  is what the mini-player and the player show for the video. Found by searching the songs
 *  for the video's cleaned title and checking the artist; no match keeps the video's picture.
 *  One search per video, remembered for the session.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */
object SongCovers {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lookups = BoundedAsyncLookupCache<String, String>(MAX_LOOKUP_ENTRIES)

    /** The cover already found for [mediaId] (null if none, or not looked up yet). */
    fun cached(mediaId: String): String? = lookups.cached(mediaId)

    /** The square song cover for the music video [metadata], or null. */
    suspend fun coverFor(metadata: MediaMetadata): String? {
        if (!metadata.isMusicVideo) return null
        return lookups.getOrLoad(metadata.id, scope) { search(metadata) }
    }

    private suspend fun search(metadata: MediaMetadata): String? {
        val artists = metadata.artists.map { cleanChannelName(it.name) }.filter { it.isNotBlank() }
        val title = cleanVideoTitle(metadata.title, artists)
        if (title.isBlank()) return null
        val query = listOfNotNull(title, artists.firstOrNull()).joinToString(" ")
        val songs =
            YouTube
                .search(query, YouTube.SearchFilter.FILTER_SONG)
                .getOrNull()
                ?.items
                ?.filterIsInstance<SongItem>()
                .orEmpty()
        val match = songs.firstOrNull { songMatches(title, artists, it.title, it.artists.map { artist -> artist.name }) } ?: return null
        return match.thumbnail.resize(width = 1080, height = 1080, ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal)
    }
}

/**
 * Single-source-of-truth cover resolver used by both [moe.rukamori.archivetune.playback.PlayerConnection]
 * and [moe.rukamori.archivetune.playback.MusicService] AutoDJ decks:
 * 1. Enriched album artwork from [peekEnrichedAlbumUrl] (if non-blank).
 * 2. Cached square song cover from [peekCachedSongCover] for music videos (if non-blank).
 * 3. Raw [MediaMetadata.thumbnailUrl] (if non-blank), else [fallbackUrl].
 */
fun resolvePreferredCoverUrl(
    metadata: MediaMetadata?,
    peekEnrichedAlbumUrl: (albumKey: String?, albumAlias: String?) -> String?,
    fallbackUrl: String? = null,
    peekCachedSongCover: (mediaId: String) -> String? = SongCovers::cached,
): String? {
    if (metadata == null) return fallbackUrl?.takeIf { it.isNotBlank() }
    val albumKey =
        metadata.album?.id?.takeIf { it.isNotBlank() }?.let { MetadataNormalization.albumEntityKey(it) }
    val albumAlias =
        metadata.album?.title?.takeIf { it.isNotBlank() }?.let { albumTitle ->
            MetadataNormalization.albumLookupAlias(
                metadata.artists.firstOrNull()?.name.orEmpty(),
                albumTitle,
            )
        }
    val enrichedAlbumCover =
        if (albumKey != null || albumAlias != null) {
            peekEnrichedAlbumUrl(albumKey, albumAlias)
        } else {
            null
        }
    if (!enrichedAlbumCover.isNullOrBlank()) {
        return enrichedAlbumCover
    }
    if (metadata.isMusicVideo) {
        val cached = peekCachedSongCover(metadata.id)
        if (!cached.isNullOrBlank()) return cached
    }
    return metadata.thumbnailUrl?.takeIf { it.isNotBlank() }
        ?: fallbackUrl?.takeIf { it.isNotBlank() }
}

/** Convenience overload delegating enriched album lookup to [enrichmentRegistry]. */
fun resolvePreferredCoverUrl(
    metadata: MediaMetadata?,
    enrichmentRegistry: MetadataEnrichmentRegistry?,
    fallbackUrl: String? = null,
): String? =
    resolvePreferredCoverUrl(
        metadata = metadata,
        peekEnrichedAlbumUrl = { albumKey, albumAlias -> enrichmentRegistry?.peekImageUrl(albumKey, albumAlias) },
        fallbackUrl = fallbackUrl,
    )

private const val MAX_LOOKUP_ENTRIES = 256

/** Thread-safe LRU for shared in-flight lookups. Null results and failures are immediately retriable. */
internal class BoundedAsyncLookupCache<K : Any, V : Any>(
    private val maxEntries: Int,
) {
    private class Entry<V : Any> {
        lateinit var deferred: Deferred<V?>

        @Volatile
        var value: V? = null

        @Volatile
        var completed = false
    }

    private val lock = Any()
    private val entries =
        object : LinkedHashMap<K, Entry<V>>(maxEntries + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean = size > maxEntries
        }

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    fun cached(key: K): V? = synchronized(lock) { entries[key]?.takeIf(Entry<V>::completed)?.value }

    fun size(): Int = synchronized(lock) { entries.size }

    suspend fun getOrLoad(
        key: K,
        scope: CoroutineScope,
        loader: suspend () -> V?,
    ): V? {
        val entry =
            synchronized(lock) {
                entries[key] ?: Entry<V>().also { newEntry ->
                    newEntry.deferred =
                        scope.async(start = CoroutineStart.LAZY) {
                            try {
                                loader().also { value ->
                                    newEntry.value = value
                                    newEntry.completed = true
                                    if (value == null) removeIfCurrent(key, newEntry)
                                }
                            } catch (cancelled: CancellationException) {
                                removeIfCurrent(key, newEntry)
                                throw cancelled
                            } catch (error: Exception) {
                                removeIfCurrent(key, newEntry)
                                throw error
                            }
                        }
                    entries[key] = newEntry
                    newEntry.deferred.invokeOnCompletion { error ->
                        if (error != null) removeIfCurrent(key, newEntry)
                    }
                    newEntry.deferred.start()
                }
            }
        return entry.deferred.await()
    }

    private fun removeIfCurrent(
        key: K,
        expected: Entry<V>,
    ) {
        synchronized(lock) {
            if (entries[key] === expected) entries.remove(key)
        }
    }
}

private val VideoDecoration =
    Regex(
        """\s*[\(\[][^)\]]*\b(official|video|audio|lyrics?|visuali[sz]er|mv|m/v|hd|4k|live|clip|performance)\b[^)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
private val TrailingDecoration = Regex("""\s*[-|–]\s*(official\s+)?(music\s+)?(video|audio|lyrics?\s*video|visuali[sz]er|mv)\s*$""", RegexOption.IGNORE_CASE)

/**
 * "Artist - Song (Official Music Video) [4K]" → "Song". The "Artist - " prefix goes only when it
 * names one of [artists] (a song may well have a dash of its own, "Song - 2011 Remaster").
 */
fun cleanVideoTitle(
    title: String,
    artists: List<String> = emptyList(),
): String {
    var clean = VideoDecoration.replace(title, "")
    clean = TrailingDecoration.replace(clean, "")
    val dash = Regex("""\s[-–]\s""").find(clean)
    if (dash != null) {
        val prefix = normalized(clean.substring(0, dash.range.first))
        val namesArtist = artists.map(::normalized).any { it.isNotEmpty() && (prefix.contains(it) || it.contains(prefix)) }
        if (prefix.isNotEmpty() && namesArtist) clean = clean.substring(dash.range.last + 1)
    }
    return clean.replace(Regex("""\s+"""), " ").trim().trim('"', '\'', '“', '”')
}

/** "ArtistVEVO" / "Artist - Topic" / "Artist Official" → "Artist". */
fun cleanChannelName(name: String): String =
    name
        .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""VEVO$""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+Official$""", RegexOption.IGNORE_CASE), "")
        .trim()

/** Same song: equal titles once normalised (or one starting with the other) and at least one shared artist. */
fun songMatches(
    videoTitle: String,
    videoArtists: List<String>,
    songTitle: String,
    songArtists: List<String>,
): Boolean {
    val a = normalized(videoTitle)
    val b = normalized(cleanVideoTitle(songTitle))
    if (a.isEmpty() || b.isEmpty()) return false
    val titleMatches = a == b || a.startsWith(b) || b.startsWith(a)
    val artistMatches =
        videoArtists.isEmpty() ||
            videoArtists.map(::normalized).any { video ->
                songArtists.map(::normalized).any { song -> song.isNotEmpty() && (video.contains(song) || song.contains(video)) }
            }
    return titleMatches && artistMatches
}

private fun normalized(text: String): String =
    Normalizer
        .normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("""\p{Mn}+"""), "")
        .replace(Regex("""[^\p{L}\p{N}]+"""), "")
