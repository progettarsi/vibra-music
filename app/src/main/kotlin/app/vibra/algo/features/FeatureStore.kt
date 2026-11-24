/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.features

import android.util.LruCache
import app.vibra.algo.db.AlgoDao
import moe.rukamori.archivetune.models.MediaMetadata

/** What is known about how a song sounds. Every field may be missing; missing is neutral. */
data class SongFeatures(
    val tags: Map<String, Float> = emptyMap(),
    val energy: Float? = null,
    val bpm: Float? = null,
) {
    companion object {
        val NONE = SongFeatures()
    }
}

/** An artist's tags describe their songs too, a little less surely than a song's own. */
private const val ARTIST_TAG_SHARE = 0.7f

/** Tags and audio features by song, read through a small cache so scoring a page is one query. */
class FeatureStore(private val dao: AlgoDao) {
    private val cache = LruCache<String, SongFeatures>(2_000)

    suspend fun loadFor(songs: Collection<MediaMetadata>): Map<String, SongFeatures> {
        val artists = songs.associate { song -> song.id to song.artists.mapNotNull { it.id } }
        return load(artists.keys) { artists[it].orEmpty() }
    }

    /** [artistsOf] gives a song's artists, whose tags fill in for a song that has none of its own. */
    suspend fun load(ids: Collection<String>, artistsOf: (String) -> List<String> = { emptyList() }): Map<String, SongFeatures> {
        val missing = ids.filter { cache.get(it) == null }.distinct()
        missing.chunked(300).forEach { chunk ->
            val artistKeys = chunk.flatMap(artistsOf).distinct().map(FeatureFetcher::artistKey)
            val tags = dao.tags(chunk + artistKeys).groupBy { it.songId }
            val features = dao.features(chunk).associateBy { it.songId }
            val loudness = dao.loudness(chunk).associate { it.id to it.loudnessDb }
            chunk.forEach { id ->
                val own = tags[id].orEmpty().map { it.tag to it.weight.toFloat() }
                val inherited =
                    artistsOf(id).flatMap { artist ->
                        tags[FeatureFetcher.artistKey(artist)].orEmpty().map { it.tag to it.weight.toFloat() * ARTIST_TAG_SHARE }
                    }
                val merged = mergeTags(own + inherited)
                val feature = features[id]
                val bpm = feature?.bpm?.toFloat()?.takeIf { it > 0f }
                val energy = feature?.energy?.toFloat() ?: estimateEnergy(TagVocabulary.energy(merged), bpm, loudness[id])
                cache.put(
                    id,
                    if (merged.isEmpty() && energy == null && bpm == null) SongFeatures.NONE else SongFeatures(merged, energy, bpm),
                )
            }
        }
        return ids.associateWith { cache.get(it) ?: SongFeatures.NONE }
    }

    fun invalidate(songId: String) {
        cache.remove(songId)
    }

    fun invalidateAll() = cache.evictAll()
}

/** The same tag can come from several sources; the strongest claim wins. */
internal fun mergeTags(tags: List<Pair<String, Float>>): Map<String, Float> {
    if (tags.isEmpty()) return emptyMap()
    val out = HashMap<String, Float>(tags.size)
    tags.forEach { (tag, weight) -> out[tag] = maxOf(out[tag] ?: 0f, weight.coerceIn(0f, 1f)) }
    return out
}

/**
 * Energy from whatever is known, each clue weighted by how much it can be trusted: mood and genre
 * most, tempo next, loudness least (streams are levelled, so it says little).
 */
internal fun estimateEnergy(fromTags: Float?, bpm: Float?, loudnessDb: Double?): Float? {
    var sum = 0f
    var weight = 0f
    fromTags?.let { sum += it * 0.5f; weight += 0.5f }
    bpm?.let { sum += ((it - 70f) / 100f).coerceIn(0f, 1f) * 0.3f; weight += 0.3f }
    loudnessDb?.let { sum += ((it.toFloat() + 8f) / 14f).coerceIn(0f, 1f) * 0.2f; weight += 0.2f }
    // Loudness alone is too weak a clue to call a song energetic or calm.
    return if (weight < 0.3f) null else sum / weight
}
