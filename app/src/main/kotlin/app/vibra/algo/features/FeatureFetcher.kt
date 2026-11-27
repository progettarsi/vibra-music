/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.features

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import app.vibra.algo.AlgoEngine
import app.vibra.algo.AlgoExternalKey
import app.vibra.algo.AlgoTuning
import app.vibra.algo.db.AlgoSongFeature
import app.vibra.algo.db.AlgoSongTag
import app.vibra.algo.net.AlgoHttp
import app.vibra.algo.net.OkHttpAlgoHttp
import app.vibra.algo.net.acousticBrainzHighUrl
import app.vibra.algo.net.acousticBrainzLowUrl
import app.vibra.algo.net.listenBrainzSimilarArtistsUrl
import app.vibra.algo.net.listenBrainzTopRecordingsUrl
import app.vibra.algo.net.musicBrainzArtistUrl
import app.vibra.algo.net.musicBrainzRecordingUrl
import app.vibra.algo.net.parseAcousticHigh
import app.vibra.algo.net.parseAcousticLow
import app.vibra.algo.net.parseMusicBrainzRecording
import app.vibra.algo.net.parseMusicBrainzArtist
import app.vibra.algo.net.parseSimilarArtists
import app.vibra.algo.net.parseTopRecordings
import app.vibra.algo.pool.RequestBudget
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.GLOBAL_BUCKET
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.isLowDataModeActive

/** Where a tag or a feature came from (bitmask in `algo_song_feature.sources`). */
object FeatureSource {
    const val YOUTUBE = 1
    const val MUSICBRAINZ = 2
    const val ACOUSTICBRAINZ = 8
    const val LOCAL_AUDIO = 16
    const val LYRICS = 32
}

object FeatureStatus {
    const val FOUND = 1
    const val MISSING = 2
}

private val MoodCursorKey = intPreferencesKey("vibraAlgoMoodCursor")
private val MoodAtKey = longPreferencesKey("vibraAlgoMoodAt")

/**
 * Collects what can be known about how music sounds without analysing audio: moods from YouTube's
 * own categories, genres from MusicBrainz (by artist), tempo and mood from AcousticBrainz. It works a little at a
 * time, each service inside its own daily allowance, and remembers misses so nothing is asked twice.
 */
class FeatureFetcher internal constructor(
    private val engine: AlgoEngine,
    private val context: Context,
    private val database: MusicDatabase,
    private val http: AlgoHttp = OkHttpAlgoHttp,
) {
    private val dao get() = database.algo
    private val working = Mutex()
    private val musicBrainz = RequestBudget(AlgoTuning.MUSICBRAINZ_PER_DAY, AlgoTuning.MUSICBRAINZ_PER_DAY)
    private val acousticBrainz = RequestBudget(AlgoTuning.ACOUSTICBRAINZ_PER_DAY, AlgoTuning.ACOUSTICBRAINZ_PER_DAY)
    private val listenBrainz = RequestBudget(AlgoTuning.LISTENBRAINZ_PER_DAY, AlgoTuning.LISTENBRAINZ_PER_DAY)

    private fun networkAllowed() = PowerSave.level.value == PowerSaveLevel.OFF && !context.isLowDataModeActive()

    private suspend fun externalAllowed() =
        networkAllowed() && (context.dataStore.data.first()[AlgoExternalKey] ?: true)

    /** One small round of work; safe to call often, it does nothing when there is nothing to do. */
    internal suspend fun step(youtube: RequestBudget) {
        if (!engine.active || !working.tryLock()) return
        try {
            val now = System.currentTimeMillis()
            // Local lyrics indexing runs completely offline (even when external services or network are off).
            analyzeCachedLyrics()
            if (!networkAllowed()) return
            crawlMood(youtube, now)
            if (externalAllowed()) {
                tagArtists(now)
                measureSongs(now)
            }
        } finally {
            working.unlock()
        }
    }

    /** Extracts circadian context and mood tags from locally cached lyrics in small offline batches. */
    private suspend fun analyzeCachedLyrics() {
        val pending = runCatching { dao.unanalyzedLyrics(FeatureSource.LYRICS, AlgoTuning.LYRICS_BATCH_SIZE) }.getOrDefault(emptyList())
        if (pending.isEmpty()) return
        val tagsToWrite = ArrayList<AlgoSongTag>()
        val changedIds = ArrayList<String>()
        for (row in pending) {
            val extracted = LyricContextAnalyzer.analyzeLyrics(row.lyrics)
            extracted.forEach { (tag, weight) ->
                tagsToWrite += AlgoSongTag(row.id, tag, weight.toDouble(), FeatureSource.LYRICS)
            }
            if (extracted.isNotEmpty()) changedIds += row.id
        }
        if (tagsToWrite.isNotEmpty()) dao.upsertTags(tagsToWrite)
        dao.markFeatureSourceBit(pending.map { it.id }, FeatureSource.LYRICS)
        changedIds.forEach(engine.features::invalidate)
    }

    /** Tags the songs of one of YouTube's mood or genre categories; a different one each time. */
    private suspend fun crawlMood(youtube: RequestBudget, now: Long) {
        val prefs = context.dataStore.data.first()
        if (now - (prefs[MoodAtKey] ?: 0L) < AlgoTuning.MOOD_CRAWL_EVERY_MS || !youtube.take(4, now)) return
        val categories = YouTube.moodAndGenres().getOrNull()?.flatMap { it.items }.orEmpty()
        if (categories.isEmpty()) return
        val cursor = prefs[MoodCursorKey] ?: 0
        val category = categories[Math.floorMod(cursor, categories.size)]
        context.dataStore.edit {
            it[MoodCursorKey] = cursor + 1
            it[MoodAtKey] = now
        }
        val tag = TagVocabulary.category(category.title) ?: return
        val page = YouTube.browse(category.endpoint.browseId, category.endpoint.params).getOrNull() ?: return
        val items = page.items.flatMap { it.items }
        val songs = LinkedHashMap<String, Double>()
        items.filterIsInstance<SongItem>().forEach { songs[it.id] = 0.8 }
        items.filterIsInstance<PlaylistItem>().take(2).forEachIndexed { index, playlist ->
            YouTube.playlist(playlist.id).getOrNull()?.songs.orEmpty().take(150).forEach { song ->
                songs.putIfAbsent(song.id, if (index == 0) 0.8 else 0.6)
            }
        }
        if (songs.isEmpty()) return
        songs.entries.chunked(200).forEach { chunk ->
            dao.upsertTags(chunk.map { AlgoSongTag(it.key, tag, it.value, FeatureSource.YOUTUBE) })
        }
        engine.features.invalidateAll()
    }

    /** Genres of the artists that matter most to the listener, from MusicBrainz. */
    private suspend fun tagArtists(now: Long) {
        val top = engine.profile.top(AffinityKind.ARTIST, GLOBAL_BUCKET, 60, now).map { it.first }
        if (top.isEmpty()) return
        val known = dao.features(top.map(::artistKey)).associateBy { it.songId }
        val pending =
            top.filter { id ->
                val row = known[artistKey(id)]
                row == null || (row.status == FeatureStatus.MISSING && now - row.fetchedAt > AlgoTuning.MISS_RETRY_MS)
            }.take(4)
        if (pending.isEmpty()) return
        val names = database.getArtistEntitiesByIds(pending).associate { it.id to it.name }
        var changed = false
        for (id in pending) {
            val name = names[id]?.takeIf { it.isNotBlank() } ?: continue
            if (!musicBrainz.take(1, now)) break
            val found = parseMusicBrainzArtist(http.get(musicBrainzArtistUrl(name), 64_000))
            val tags = found?.let { TagVocabulary.strongest(it.tags) }.orEmpty()
            dao.replaceTags(artistKey(id), FeatureSource.MUSICBRAINZ, tags.map { AlgoSongTag(artistKey(id), it.first, it.second.toDouble(), FeatureSource.MUSICBRAINZ) })
            dao.upsertFeature(
                AlgoSongFeature(
                    songId = artistKey(id),
                    energy = null,
                    bpm = null,
                    loudness = null,
                    mbid = found?.mbid,
                    sources = FeatureSource.MUSICBRAINZ,
                    status = if (found != null) FeatureStatus.FOUND else FeatureStatus.MISSING,
                    fetchedAt = now,
                ),
            )
            changed = changed || tags.isNotEmpty()
            delay(1_100) // MusicBrainz allows one request a second.
        }
        if (changed) engine.features.invalidateAll()
    }

    /**
     * Tempo and mood of the listener's strongest songs, as measured from the audio by
     * AcousticBrainz. MusicBrainz says which recording a title is; AcousticBrainz then only sees
     * that id. Its archive stops in 2022, so recent releases come back empty and are remembered
     * as misses.
     */
    private suspend fun measureSongs(now: Long) {
        val top = engine.profile.top(AffinityKind.SONG, GLOBAL_BUCKET, 80, now).map { it.first }
        if (top.isEmpty()) return
        val known = dao.features(top).associateBy { it.songId }
        val pending =
            top.filter { id ->
                val row = known[id]
                when {
                    row == null -> true
                    // Local audio analysis already measured real BPM & energy on-device: skip external lookup.
                    (row.sources and FeatureSource.LOCAL_AUDIO) != 0 && row.bpm != null && row.energy != null -> false
                    // Only lyrics bit was set so far: still eligible for AcousticBrainz mood/tempo lookup.
                    (row.sources and FeatureSource.ACOUSTICBRAINZ) == 0 -> true
                    row.status == FeatureStatus.MISSING && now - row.fetchedAt > AlgoTuning.MISS_RETRY_MS -> true
                    else -> false
                }
            }.take(4)
        if (pending.isEmpty()) return
        val songs = database.getSongsByIds(pending).filter { !it.song.isLocal && !it.song.isPodcast }
        val mbids = LinkedHashMap<String, String?>()
        for (song in songs) {
            if (!musicBrainz.take(1, now)) break
            val artist = song.artists.firstOrNull()?.name.orEmpty()
            mbids[song.song.id] =
                parseMusicBrainzRecording(http.get(musicBrainzRecordingUrl(song.song.title, artist), 6_000), song.song.duration)
            delay(1_100) // MusicBrainz allows one request a second.
        }
        if (mbids.isEmpty()) return
        val found = mbids.values.filterNotNull().distinct()
        val measured = found.isNotEmpty() && acousticBrainz.take(2, now)
        val low = if (measured) parseAcousticLow(http.get(acousticBrainzLowUrl(found), 16_000)) else emptyMap()
        val high = if (measured) parseAcousticHigh(http.get(acousticBrainzHighUrl(found), 96_000)) else emptyMap()
        // Recordings were identified but the allowance for measuring them is spent: ask again later.
        if (found.isNotEmpty() && !measured) return
        mbids.forEach { (songId, mbid) ->
            val prev = known[songId]
            val rhythm = mbid?.let(low::get)
            val (tags, moodEnergy) = TagVocabulary.fromAcoustic(mbid?.let(high::get)?.moods.orEmpty())
            val bpm = rhythm?.bpm
            val hasLocal = prev != null && (prev.sources and FeatureSource.LOCAL_AUDIO) != 0
            dao.replaceTags(songId, FeatureSource.ACOUSTICBRAINZ, tags.map { AlgoSongTag(songId, it.first, it.second.toDouble(), FeatureSource.ACOUSTICBRAINZ) })
            dao.upsertFeature(
                AlgoSongFeature(
                    songId = songId,
                    energy = if (hasLocal && prev.energy != null) prev.energy else moodEnergy?.let { estimateEnergy(it, bpm?.toFloat(), null)?.toDouble() } ?: prev?.energy,
                    bpm = if (hasLocal && prev.bpm != null) prev.bpm else bpm ?: prev?.bpm,
                    loudness = if (hasLocal && prev.loudness != null) prev.loudness else rhythm?.loudness ?: prev?.loudness,
                    mbid = mbid ?: prev?.mbid,
                    sources = (prev?.sources ?: 0) or FeatureSource.ACOUSTICBRAINZ,
                    status = if (bpm != null || tags.isNotEmpty() || moodEnergy != null || hasLocal) FeatureStatus.FOUND else FeatureStatus.MISSING,
                    fetchedAt = now,
                ),
            )
            engine.features.invalidate(songId)
        }
    }

    /**
     * Popular songs of artists that people who listen to [artistId] also listen to, according to
     * ListenBrainz. The names are then looked up on YouTube, which costs [youtube] requests.
     */
    internal suspend fun similarArtistsSongs(artistId: String, knownArtists: Set<String>, youtube: RequestBudget): List<Pair<MediaMetadata, Double>> {
        if (!externalAllowed()) return emptyList()
        val now = System.currentTimeMillis()
        val mbid = dao.features(listOf(artistKey(artistId))).firstOrNull()?.mbid ?: return emptyList()
        if (!listenBrainz.take(3, now)) return emptyList()
        val neighbours =
            parseSimilarArtists(http.get(listenBrainzSimilarArtistsUrl(mbid), 24_000))
                .filter { it.name.lowercase() !in knownArtists }
                .take(2)
        val out = ArrayList<Pair<MediaMetadata, Double>>()
        for (neighbour in neighbours) {
            val recordings = parseTopRecordings(http.get(listenBrainzTopRecordingsUrl(neighbour.mbid), 96_000), limit = 3)
            for (recording in recordings) {
                if (!youtube.take(1, now)) return out
                val match =
                    YouTube.search("${recording.artist} ${recording.title}", YouTube.SearchFilter.FILTER_SONG).getOrNull()
                        ?.items.orEmpty().filterIsInstance<SongItem>()
                        .firstOrNull { song -> song.artists.any { it.name.equals(recording.artist, ignoreCase = true) } }
                if (match != null) out += match.toMediaMetadata() to 0.5
            }
        }
        return out
    }

    companion object {
        /** Artists share the tag and feature tables with songs, under a prefixed key. */
        fun artistKey(artistId: String) = "artist:$artistId"
    }
}
