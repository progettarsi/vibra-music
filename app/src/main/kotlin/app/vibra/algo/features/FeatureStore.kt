/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.features

import android.util.LruCache
import app.vibra.algo.db.AlgoDao
import app.vibra.algo.db.AlgoSongTag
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

/**
 * Tags, lyrical context, and audio features by song, read through a small LRU cache so scoring a
 * page stays fast. Combines:
 * - Persisted tags (`algo_song_tag` from YouTube moods, MusicBrainz, AcousticBrainz, Lyrics)
 * - Local audio profiles (`algo_song_feature` + fallback to `dj_track_profile` for BPM & energy)
 * - On-demand Tier-1 lyrical context extraction from cached `lyrics` (persisted once parsed)
 * - Lightweight in-memory Tier-2 title/album cues when lyrics are not cached yet
 */
class FeatureStore(private val dao: AlgoDao) {
    private val cache = LruCache<String, SongFeatures>(2_000)

    suspend fun loadFor(songs: Collection<MediaMetadata>): Map<String, SongFeatures> {
        val artists = songs.associate { song -> song.id to song.artists.mapNotNull { it.id } }
        val titles = songs.associate { song -> song.id to song.title }
        val albums = songs.associate { song -> song.id to song.album?.title }
        return load(
            ids = artists.keys,
            artistsOf = { artists[it].orEmpty() },
            titleOf = { titles[it] },
            albumOf = { albums[it] },
        )
    }

    /** [artistsOf] gives a song's artists, whose tags fill in for a song that has none of its own. */
    suspend fun load(
        ids: Collection<String>,
        artistsOf: (String) -> List<String> = { emptyList() },
        titleOf: (String) -> String? = { null },
        albumOf: (String) -> String? = { null },
    ): Map<String, SongFeatures> {
        val missing = ids.filter { cache.get(it) == null }.distinct()
        missing.chunked(300).forEach { chunk ->
            val artistKeys = chunk.flatMap(artistsOf).distinct().map(FeatureFetcher::artistKey)
            val tags = dao.tags(chunk + artistKeys).groupBy { it.songId }
            val features = dao.features(chunk).associateBy { it.songId }
            val loudness = dao.loudness(chunk).associate { it.id to it.loudnessDb }

            val needDj =
                chunk.filter { id ->
                    val f = features[id]
                    f == null || f.bpm == null || f.energy == null || (f.sources and FeatureSource.LOCAL_AUDIO) == 0
                }
            val djProfiles =
                if (needDj.isEmpty()) emptyMap()
                else runCatching { dao.djProfiles(needDj).associateBy { it.mediaId } }.getOrDefault(emptyMap())

            val needLyrics =
                chunk.filter { id ->
                    val f = features[id]
                    val alreadyMarked = f != null && (f.sources and FeatureSource.LYRICS) != 0
                    val hasLyricTag = tags[id].orEmpty().any { it.source == FeatureSource.LYRICS }
                    !alreadyMarked && !hasLyricTag
                }
            val cachedLyrics =
                if (needLyrics.isEmpty()) emptyMap()
                else runCatching { dao.lyrics(needLyrics).associate { it.id to it.lyrics } }.getOrDefault(emptyMap())

            val newLyricTags = ArrayList<AlgoSongTag>()
            val newLyricIds = ArrayList<String>()

            chunk.forEach { id ->
                val own = tags[id].orEmpty().map { it.tag to it.weight.toFloat() }
                val inherited =
                    artistsOf(id).flatMap { artist ->
                        tags[FeatureFetcher.artistKey(artist)].orEmpty().map { it.tag to it.weight.toFloat() * ARTIST_TAG_SHARE }
                    }
                val feature = features[id]
                val parsedLyrics =
                    cachedLyrics[id]?.let { raw ->
                        val extracted = LyricContextAnalyzer.analyzeLyrics(raw)
                        extracted.forEach { (tag, weight) ->
                            newLyricTags += AlgoSongTag(id, tag, weight.toDouble(), FeatureSource.LYRICS)
                        }
                        newLyricIds += id
                        extracted.entries.map { it.key to it.value }
                    }

                val hasAnyLyricsTag = parsedLyrics != null || tags[id].orEmpty().any { it.source == FeatureSource.LYRICS }
                val titleCues =
                    if (hasAnyLyricsTag) emptyList()
                    else LyricContextAnalyzer.analyzeTitle(titleOf(id), albumOf(id)).entries.map { it.key to it.value }

                val merged = mergeTags(own + inherited + parsedLyrics.orEmpty() + titleCues)

                val djEst = djProfiles[id]?.let { LocalAudioFeatures.fromDjProfile(it) }
                val hasLocalFeature = feature != null && (feature.sources and FeatureSource.LOCAL_AUDIO) != 0
                val bpm =
                    when {
                        hasLocalFeature && feature.bpm != null && feature.bpm > 0.0 -> feature.bpm.toFloat()
                        djEst?.bpm != null -> djEst.bpm
                        else -> feature?.bpm?.toFloat()?.takeIf { it > 0f }
                    }
                val energy =
                    when {
                        hasLocalFeature && feature.energy != null -> feature.energy.toFloat()
                        djEst?.energy != null -> djEst.energy
                        feature?.energy != null -> feature.energy.toFloat()
                        else -> estimateEnergy(TagVocabulary.energy(merged), bpm, djEst?.loudnessDb?.toDouble() ?: loudness[id])
                    }

                val built =
                    if (merged.isEmpty() && energy == null && bpm == null) SongFeatures.NONE
                    else SongFeatures(merged, energy, bpm)
                cache.put(id, built)
            }

            if (newLyricTags.isNotEmpty()) {
                runCatching { dao.upsertTags(newLyricTags) }
            }
            if (newLyricIds.isNotEmpty()) {
                runCatching { dao.markFeatureSourceBit(newLyricIds, FeatureSource.LYRICS) }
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
