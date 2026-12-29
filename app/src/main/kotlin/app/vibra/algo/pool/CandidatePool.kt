/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.pool

import android.content.Context
import app.vibra.algo.AlgoEngine
import app.vibra.algo.AlgoTuning
import app.vibra.algo.db.AlgoCandidate
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.bucketOf
import app.vibra.algo.profile.rotate
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import java.util.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.utils.isLowDataModeActive
import timber.log.Timber

@Serializable
internal data class StoredArtist(val id: String? = null, val name: String = "")

private val json = Json { ignoreUnknownKeys = true }

internal fun encodeArtists(artists: List<MediaMetadata.Artist>): String =
    json.encodeToString(artists.map { StoredArtist(it.id, it.name) })

internal fun decodeArtists(stored: String): List<MediaMetadata.Artist> =
    runCatching { json.decodeFromString<List<StoredArtist>>(stored) }
        .getOrDefault(emptyList())
        .map { MediaMetadata.Artist(it.id, it.name) }

internal fun AlgoCandidate.toMetadata() =
    MediaMetadata(
        id = songId,
        title = title,
        artists = decodeArtists(artistsJson),
        duration = duration,
        thumbnailUrl = thumbnailUrl,
        album = albumId?.let { MediaMetadata.Album(it, albumTitle.orEmpty()) },
        explicit = explicit,
    )

internal fun MediaMetadata.toCandidate(source: Int, seedId: String?, weight: Double, now: Long) =
    AlgoCandidate(
        songId = id,
        title = title,
        artistsJson = encodeArtists(artists),
        albumId = album?.id,
        albumTitle = album?.title,
        duration = duration,
        thumbnailUrl = thumbnailUrl,
        explicit = explicit,
        source = source,
        seedId = seedId,
        weight = weight,
        discovery = true,
        addedAt = now,
        servedAt = null,
    )

/** Where a candidate was found. */
object CandidateSource {
    const val RELATED_CACHED = 1
    const val RELATED = 2
    const val PLAYLISTS = 3
    const val ARTISTS = 4
    const val LISTENBRAINZ = 5
}

/** Keeps the count of network requests the engine made on its own, by the hour and by the day. */
internal class RequestBudget(private val perHour: Int, private val perDay: Int) {
    private val times = ArrayDeque<Long>()

    @Synchronized
    fun take(count: Int, now: Long): Boolean {
        while (times.isNotEmpty() && now - times.first() > AlgoTuning.DAY_MS) times.removeFirst()
        val hour = times.count { now - it <= 60 * AlgoTuning.MINUTE_MS }
        if (hour + count > perHour || times.size + count > perDay) return false
        repeat(count) { times.addLast(now) }
        return true
    }
}

/**
 * The engine's own candidates: songs the listener already loves ("familiar") and songs it found
 * by itself. Finding them is driven by events (a like, a discovery that was played through, a
 * reserve running low), never by a per-track network call, and it stays inside a request budget.
 */
class CandidatePool internal constructor(
    private val engine: AlgoEngine,
    private val context: Context,
    private val database: MusicDatabase,
) {
    private val dao get() = database.algo
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refilling = Mutex()
    private val random = Random()
    private val budget = RequestBudget(AlgoTuning.POOL_REQUESTS_PER_HOUR, AlgoTuning.POOL_REQUESTS_PER_DAY)
    private var lastCachedRefill = 0L
    private var round = 0

    suspend fun blockedArtists(): Set<String> = database.getBlockedArtistIds().toSet()

    /** Songs to offer next to YouTube's proposals, each with a prior in 0..1. */
    suspend fun extras(exclude: Set<String>, bucket: Int, now: Long, limit: Int): List<Pair<MediaMetadata, Double>> {
        val blocked = database.getBlockedArtistIds().toSet()
        fun allowed(song: MediaMetadata) = song.id !in exclude && song.artists.none { it.id != null && it.id in blocked }
        val familiar = familiar(bucket, now, limit).filter(::allowed).map { it to AlgoTuning.FAMILIAR_PRIOR }
        val rawFound =
            dao.unservedCandidates(limit * 2)
                .map { it.toMetadata() to it.weight.coerceIn(0.05, 1.0) }
                .filter { allowed(it.first) }
        val found =
            rotate(
                rawFound.map { pair ->
                    val discount = if (engine.profile.served(pair.first.id, now)) 0.35 else 1.0
                    pair to pair.second * discount
                },
                limit,
                random,
            )
        return (familiar + found).distinctBy { it.first.id }
    }

    /**
     * The listener's own strong songs for this moment, straight from the library. They are drawn
     * from a wider top, the stronger more often, so the same handful does not come back every
     * time; songs heard minutes ago are left out and songs heard a lot lately come up less.
     */
    suspend fun familiar(bucket: Int, now: Long, limit: Int): List<MediaMetadata> {
        val profile = engine.profile
        val top = profile.top(AffinityKind.SONG, bucket, limit * AlgoTuning.FAMILIAR_DRAW, now)
        val momentum = profile.topMomentumSongs(now, limit)
        val combined = LinkedHashMap<String, Double>(top.size + momentum.size)
        top.forEach { (id, affinity) -> combined[id] = affinity }
        momentum.forEach { (id, m) ->
            val base = combined[id] ?: profile.affinity(AffinityKind.SONG, id, bucket, now).coerceAtLeast(0.25)
            // Current-week obsessions get a strong lift in the familiar draw so they are never
            // drowned out by older saturated favourites.
            combined[id] = base + 0.85 * m
        }
        val ids =
            rotate(
                combined.entries.map { (id, weight) ->
                    val loopRelief = profile.voluntaryLoopRelief(id, now).coerceIn(0.0, 1.0)
                    val effectiveFatigue =
                        profile.fatigue(id, now) * (1.0 - AlgoTuning.VOLUNTARY_LOOP_MAX_RELIEF * loopRelief)
                    id to weight * (1.0 - profile.rest(id, now)) * (1.0 - 0.7 * effectiveFatigue)
                },
                limit,
                random,
            )
        if (ids.isEmpty()) return emptyList()
        val byId = database.getSongsByIds(ids).associateBy { it.song.id }
        return ids.mapNotNull { byId[it] }
            .filter { !it.song.isPodcast }
            .map { it.toMediaMetadata().copy(liked = it.song.liked, inLibrary = it.song.inLibrary) }
    }

    /** Songs that mattered once and have not been heard for a while. */
    suspend fun faded(now: Long, limit: Int): List<MediaMetadata> {
        val ids = engine.profile.faded(limit, now)
        if (ids.isEmpty()) return emptyList()
        return database.getSongsByIds(ids)
            .filter { !it.song.isPodcast }
            .map { it.toMediaMetadata().copy(liked = it.song.liked, inLibrary = it.song.inLibrary) }
    }

    /** Found songs still waiting to be offered, rotated by weight so all sources surface. */
    suspend fun found(limit: Int): List<MediaMetadata> {
        val now = System.currentTimeMillis()
        val raw = dao.unservedCandidates(limit * 2)
        return rotate(
            raw.map { row ->
                val discount = if (engine.profile.served(row.songId, now)) 0.35 else 1.0
                row.toMetadata() to row.weight.coerceIn(0.05, 1.0) * discount
            },
            limit,
            random,
        )
    }

    suspend fun markServed(ids: List<String>, now: Long) {
        if (ids.isNotEmpty()) dao.markServed(ids, now)
    }

    /** The daily tidy-up, plus a few rounds of tag collecting while the phone is idle. */
    suspend fun maintain(now: Long) {
        trim(now)
        repeat(3) { engine.fetcher.step(budget) }
    }

    /** Asks for more candidates; [seed] is a song the listener just showed they like. */
    fun requestRefill(seed: MediaMetadata? = null) {
        if (!engine.active) return
        scope.launch {
            if (!refilling.tryLock()) return@launch
            try {
                engine.awaitReady()
                refill(seed)
                engine.fetcher.step(budget)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w("Algo refill failed: %s", error.javaClass.simpleName)
            } finally {
                refilling.unlock()
            }
        }
    }

    private suspend fun refill(seed: MediaMetadata?) {
        val now = System.currentTimeMillis()
        val bucket = bucketOf(now)
        val top = familiar(bucket, now, 12)

        // Related songs the app already cached while playing: free, so always the first source.
        if (now - lastCachedRefill > 30 * AlgoTuning.MINUTE_MS) {
            lastCachedRefill = now
            val counts = HashMap<String, Pair<MediaMetadata, Int>>()
            withContext(Dispatchers.IO) {
                (listOfNotNull(seed) + top).take(12).forEach { from ->
                    database.relatedSongs(from.id).forEach { song ->
                        if (!song.song.isPodcast && !song.song.liked && song.song.inLibrary == null) {
                            val known = counts[song.song.id]
                            counts[song.song.id] = (known?.first ?: song.toMediaMetadata()) to (known?.second ?: 0) + 1
                        }
                    }
                }
            }
            store(counts.values.map { it.first to (0.35 + 0.15 * it.second).coerceAtMost(0.9) }, CandidateSource.RELATED_CACHED, seed?.id, now)
        }

        val momentumIds = engine.profile.topMomentumSongs(now, 6).map { it.first }
        val momentumSeed =
            if (seed == null && momentumIds.isNotEmpty() && random.nextBoolean()) {
                database.getSongsByIds(listOf(momentumIds.shuffled(random).first()))
                    .firstOrNull { !it.song.isPodcast }
                    ?.toMediaMetadata()
            } else {
                null
            }
        val from = seed ?: momentumSeed ?: top.shuffled(random).firstOrNull() ?: return
        if (!mayUseNetwork() || (seed == null && dao.unservedCandidateCount() >= AlgoTuning.POOL_LOW_WATER)) {
            trim(now)
            return
        }
        when (round++ % 4) {
            0 -> if (budget.take(2, now)) store(related(from), CandidateSource.RELATED, from.id, now)
            1 -> if (budget.take(4, now)) store(fromPlaylists(from), CandidateSource.PLAYLISTS, from.id, now)
            2 -> if (budget.take(3, now)) store(fromArtists(from), CandidateSource.ARTISTS, from.id, now)
            else -> store(fromListenBrainz(top + listOfNotNull(seed), now), CandidateSource.LISTENBRAINZ, from.id, now)
        }
        trim(now)
    }

    private fun mayUseNetwork(): Boolean =
        PowerSave.level.value == PowerSaveLevel.OFF && !context.isLowDataModeActive()

    private suspend fun store(found: List<Pair<MediaMetadata, Double>>, source: Int, seedId: String?, now: Long) {
        val fresh = found.filter { (song, _) -> song.duration != 0 && !engine.profile.known(song.id) && !song.isPodcast }
        if (fresh.isNotEmpty()) dao.addCandidates(fresh.map { (song, weight) -> song.toCandidate(source, seedId, weight, now) })
    }

    private suspend fun trim(now: Long) {
        val preset = engine.currentMode.profile()
        dao.pruneCandidates(
            servedBefore = now - preset.poolServedRetentionMs,
            addedBefore = now - preset.poolUnservedRetentionMs,
        )
        dao.capCandidates(AlgoTuning.CANDIDATE_CAP)
    }

    /** Songs of artists that listeners of one of the listener's own artists also play (ListenBrainz). */
    private suspend fun fromListenBrainz(songs: List<MediaMetadata>, now: Long): List<Pair<MediaMetadata, Double>> {
        val artistIds = songs.flatMap { song -> song.artists.mapNotNull { it.id } }.distinct()
        val known =
            dao.artistNames(engine.profile.top(AffinityKind.ARTIST, bucketOf(now), 200, now).map { it.first })
                .mapTo(HashSet()) { it.name.lowercase() }
        // The first artist MusicBrainz already identified; the others get their turn on later rounds.
        artistIds.shuffled().forEach { artistId ->
            val found = engine.fetcher.similarArtistsSongs(artistId, known, budget)
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    /** What YouTube lists as related to a song. */
    private suspend fun related(seed: MediaMetadata): List<Pair<MediaMetadata, Double>> {
        val endpoint = YouTube.next(WatchEndpoint(videoId = seed.id)).getOrNull()?.relatedEndpoint ?: return emptyList()
        val songs = YouTube.related(endpoint).getOrNull()?.songs.orEmpty()
        return songs.filter { it.id != seed.id }.mapIndexed { index, song ->
            song.toMediaMetadata() to (0.6 - 0.02 * index).coerceAtLeast(0.3)
        }
    }

    /**
     * Songs that other people keep next to this one in their public playlists. A song found in
     * several playlists is a stronger candidate than YouTube's own "related".
     */
    private suspend fun fromPlaylists(seed: MediaMetadata): List<Pair<MediaMetadata, Double>> {
        val query = "${seed.title} ${seed.artists.firstOrNull()?.name.orEmpty()}".trim()
        val playlists =
            YouTube.search(query, YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST).getOrNull()
                ?.items.orEmpty().filterIsInstance<PlaylistItem>().take(3)
        val counts = LinkedHashMap<String, Pair<SongItem, Int>>()
        playlists.forEach { playlist ->
            val songs = YouTube.playlist(playlist.id).getOrNull()?.songs.orEmpty()
            // A playlist that does not hold the seed is about something else.
            if (songs.none { it.id == seed.id } && playlists.size > 1) return@forEach
            songs.distinctBy { it.id }.take(100).forEach { song ->
                if (song.id != seed.id) counts[song.id] = song to (counts[song.id]?.second ?: 0) + 1
            }
        }
        val ranked = counts.values.sortedByDescending { it.second }
        val shared = ranked.filter { it.second >= 2 }
        return (if (shared.size >= 5) shared else ranked).take(30).map { (song, count) ->
            song.toMediaMetadata() to (0.4 + 0.2 * (count - 1)).coerceAtMost(0.9)
        }
    }

    /** The best-known songs of the artists listed next to an artist the listener loves. */
    private suspend fun fromArtists(seed: MediaMetadata): List<Pair<MediaMetadata, Double>> {
        val artistId = seed.artists.firstOrNull { it.id != null }?.id ?: return emptyList()
        val now = System.currentTimeMillis()
        val neighbours =
            YouTube.artist(artistId).getOrNull()?.sections.orEmpty()
                .flatMap { it.items }.filterIsInstance<ArtistItem>()
                .filter { engine.profile.affinity(AffinityKind.ARTIST, it.id, bucketOf(now), now) <= 0.1 }
                .take(2)
        return neighbours.flatMap { artist ->
            YouTube.artist(artist.id).getOrNull()?.sections.orEmpty()
                .firstOrNull { section -> section.items.any { it is SongItem } }
                ?.items.orEmpty().filterIsInstance<SongItem>().take(5)
                .map { it.toMediaMetadata() to 0.45 }
        }
    }
}
