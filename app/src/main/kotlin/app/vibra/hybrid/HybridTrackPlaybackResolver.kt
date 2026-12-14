/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.hybrid

import android.content.Context
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.metadata.MetadataNormalization
import app.vibra.metadata.db.EnrichmentAndHybridDao
import app.vibra.metadata.db.HybridTrackResolutionEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import timber.log.Timber
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class HybridTrackQuery(
    val hybridTrackKey: String,
    val title: String,
    val artists: List<String>,
    val durationSec: Int,
    val albumTitle: String? = null,
    val isrc: String? = null,
) {
    val expectedDurationMs: Long
        get() = durationSec.coerceAtLeast(0) * 1_000L
}

data class ResolvedYouTubeMatch(
    val videoId: String,
    val isVideo: Boolean,
    val matchedTitle: String?,
    val matchedDurationSec: Int?,
    val score: Double,
)

/** Abstraction for YouTube search so [HybridTrackPlaybackResolver] is deterministically unit-testable. */
interface HybridYouTubeSearcher {
    suspend fun searchSongs(query: String): List<SongItem>
    suspend fun searchVideos(query: String): List<SongItem>
}

/** Persistence abstraction for [HybridTrackPlaybackResolver.HYBRID_MATCHER_VERSION] cache purging. */
internal interface HybridMatcherVersionStore {
    fun getVersion(): Int
    fun setVersion(version: Int)
}

internal class SharedPrefsHybridMatcherVersionStore(
    context: Context,
) : HybridMatcherVersionStore {
    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getVersion(): Int = prefs.getInt(KEY_MATCHER_VERSION, 0)

    override fun setVersion(version: Int) {
        prefs.edit().putInt(KEY_MATCHER_VERSION, version).apply()
    }

    private companion object {
        const val PREFS_NAME = "vibra_hybrid_matcher"
        const val KEY_MATCHER_VERSION = "hybrid_matcher_version"
    }
}

@Singleton
class DefaultHybridYouTubeSearcher
    @Inject
    constructor() : HybridYouTubeSearcher {
        override suspend fun searchSongs(query: String): List<SongItem> =
            YouTube
                .search(query = query, filter = YouTube.SearchFilter.FILTER_SONG)
                .getOrThrow()
                .items
                .filterIsInstance<SongItem>()
                .distinctBy { it.id }

        override suspend fun searchVideos(query: String): List<SongItem> =
            YouTube
                .search(query = query, filter = YouTube.SearchFilter.FILTER_VIDEO)
                .getOrThrow()
                .items
                .filterIsInstance<SongItem>()
                .distinctBy { it.id }
    }

/**
 * Lazy on-demand **fail-closed** playback resolver for hybrid album tracks (`hybridtrk:...`).
 *
 * Critical guarantees:
 * - **Zero calls on Album open**: tracks are ONLY resolved when played, or when the single
 *   immediate next track (`i + 1`) in the active queue is prefetched via [prefetchNext].
 * - **3 Mandatory Hard Gates (Fail-Closed)**:
 *   1. Artist Identity Gate (supports Topic / VEVO / Official channels, title `"Artist - Title"` prefixes,
 *      and collaborative albums such as *Casa Gospel* `"thasup & Mara Sattei"`).
 *   2. Strict Title & Variant Fidelity Gate (word-boundary variant rejection on raw candidate titles,
 *      symmetric tag cleanup preserving `"r()t()nda"` / `"o()o"`, exact ordered token check on short titles).
 *   3. Strict Duration Tolerance Gate (`max(7s, 6%)` on `FILTER_SONG`, `max(10s, 8%)` on `FILTER_VIDEO`).
 * - **Automatic Poisoned-Cache Purge**: bumping [HYBRID_MATCHER_VERSION] lazily clears
 *   `hybrid_track_resolution` once on `Dispatchers.IO` before any Room cache read.
 * - **Transient Error Safety**: network/timeout failures are NEVER cached as 6h negative misses.
 */
@Singleton
class HybridTrackPlaybackResolver internal constructor(
    private val dao: EnrichmentAndHybridDao?,
    private val searcher: HybridYouTubeSearcher,
    private val versionStore: HybridMatcherVersionStore? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        database: MusicDatabase,
        searcher: DefaultHybridYouTubeSearcher,
    ) : this(
        dao = database.metadataEnrichment,
        searcher = searcher,
        versionStore = SharedPrefsHybridMatcherVersionStore(context),
    )

    private data class CacheEntry(
        val match: ResolvedYouTubeMatch?,
        val expiresAtMs: Long,
    )

    private enum class RejectReason {
        ARTIST,
        VARIANT,
        TITLE,
        DURATION,
        THRESHOLD,
    }

    private data class CandidateEvaluation(
        val match: ResolvedYouTubeMatch? = null,
        val albumMatched: Boolean = false,
        val durationDiffMs: Long? = null,
        val rejectReason: RejectReason? = null,
    )

    private data class SearchOutcome(
        val match: ResolvedYouTubeMatch?,
        val hadSearchError: Boolean,
    )

    private data class ArtistGateResult(
        val score: Double,
        val matchedViaTitlePrefix: Boolean,
        val isOfficialChannel: Boolean,
    )

    private data class ExpectedArtistSpec(
        val primaryQueryName: String,
        val primaryNormalized: String,
        val allNormalized: List<String>,
    )

    private val scope =
        CoroutineScope(
            SupervisorJob() + ioDispatcher + VibraHealthLogger.exceptionHandler("HybridTrackPlaybackResolver"),
        )
    private val cacheLock = Any()
    private val memoryCache =
        object : LinkedHashMap<String, CacheEntry>(MAX_CACHE_ENTRIES + 2, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
                size > MAX_CACHE_ENTRIES
        }
    private val inFlight = ConcurrentHashMap<String, Deferred<ResolvedYouTubeMatch?>>()
    private val resolveSemaphore = Semaphore(permits = 2)
    private val versionMutex = Mutex()
    @Volatile
    private var cacheVersionVerified = false
    private val prefetchLock = Any()
    private var activePrefetchKey: String? = null
    private var activePrefetchJob: Job? = null

    fun peekResolvedVideoId(hybridTrackKey: String): String? {
        val now = clock()
        return synchronized(cacheLock) {
            memoryCache[hybridTrackKey]?.takeIf { it.expiresAtMs > now }?.match?.videoId
        }
    }

    suspend fun resolve(query: HybridTrackQuery): ResolvedYouTubeMatch? {
        if (!query.hybridTrackKey.isHybridTrackId() || query.title.isBlank()) return null
        val now = clock()

        // 1. In-memory LRU hit (only after cache version check has passed so stale entries are never returned)
        if (cacheVersionVerified || versionStore == null) {
            synchronized(cacheLock) {
                memoryCache[query.hybridTrackKey]?.takeIf { it.expiresAtMs > now }?.let {
                    return it.match
                }
            }
        }

        // 2. Deduplicated lookup (Version Purge -> Room -> Multi-Pass YouTube Song -> Video fallback)
        val deferred =
            inFlight.computeIfAbsent(query.hybridTrackKey) {
                scope.async {
                    try {
                        resolveInternal(query)
                    } finally {
                        inFlight.remove(query.hybridTrackKey)
                    }
                }
            }
        return deferred.await()
    }

    suspend fun resolve(metadata: MediaMetadata): ResolvedYouTubeMatch? =
        resolve(
            HybridTrackQuery(
                hybridTrackKey = metadata.id,
                title = metadata.title,
                artists = metadata.artists.map { it.name }.filter { it.isNotBlank() },
                durationSec = metadata.duration.coerceAtLeast(0),
                albumTitle = metadata.album?.title?.takeIf { it.isNotBlank() },
            ),
        )

    /**
     * Silently prefetches ONLY the single next hybrid track (`i + 1`) in the active queue.
     * Cancels any outdated prefetch if the user skips tracks rapidly.
     */
    fun prefetchNext(metadata: MediaMetadata?) {
        if (metadata == null || !metadata.id.isHybridTrackId()) {
            cancelPrefetch()
            return
        }
        val key = metadata.id
        if (peekResolvedVideoId(key) != null) return
        synchronized(prefetchLock) {
            if (activePrefetchKey == key && activePrefetchJob?.isActive == true) return
            activePrefetchJob?.cancel()
            activePrefetchKey = key
            activePrefetchJob =
                scope.launch {
                    runCatchingCancellable { resolve(metadata) }
                }
        }
    }

    fun cancelPrefetch() {
        synchronized(prefetchLock) {
            activePrefetchJob?.cancel()
            activePrefetchJob = null
            activePrefetchKey = null
        }
    }

    private suspend fun ensureCacheVersionFresh() {
        val store = versionStore ?: return
        if (cacheVersionVerified) return
        versionMutex.withLock {
            if (cacheVersionVerified) return
            val stored = runCatching { store.getVersion() }.getOrDefault(0)
            if (stored < HYBRID_MATCHER_VERSION) {
                val cleared =
                    runCatchingCancellable {
                        dao?.clearAllHybridTrackResolutions()
                    }.isSuccess
                synchronized(cacheLock) {
                    memoryCache.clear()
                }
                if (cleared) {
                    runCatching { store.setVersion(HYBRID_MATCHER_VERSION) }
                    cacheVersionVerified = true
                    Timber.tag(LOG_TAG).d(
                        "Purged hybrid_track_resolution cache on matcher version bump %d -> %d",
                        stored,
                        HYBRID_MATCHER_VERSION,
                    )
                }
            } else {
                cacheVersionVerified = true
            }
        }
    }

    private suspend fun resolveInternal(query: HybridTrackQuery): ResolvedYouTubeMatch? {
        ensureCacheVersionFresh()
        val now = clock()

        // Check in-memory LRU after ensuring version freshness
        synchronized(cacheLock) {
            memoryCache[query.hybridTrackKey]?.takeIf { it.expiresAtMs > now }?.let {
                return it.match
            }
        }

        // Check persisted Room cache first
        val persisted =
            runCatchingCancellable {
                dao?.getHybridTrackResolution(query.hybridTrackKey)
            }.getOrNull()
        if (persisted != null && persisted.expiresAtMs > now) {
            val match =
                persisted.resolvedVideoId?.takeIf { it.isNotBlank() }?.let { vid ->
                    ResolvedYouTubeMatch(
                        videoId = vid,
                        isVideo = persisted.resolvedIsVideo,
                        matchedTitle = persisted.resolvedTitle,
                        matchedDurationSec = persisted.resolvedDurationSec,
                        score = persisted.matchScore,
                    )
                }
            synchronized(cacheLock) {
                memoryCache[query.hybridTrackKey] = CacheEntry(match, persisted.expiresAtMs)
            }
            return match
        }

        // Network resolution bounded by semaphore
        val outcome =
            resolveSemaphore.withPermit {
                searchBestMatchOnYouTube(query)
            }

        val resolved = outcome.match
        // Never poison negative cache (6h) when searches failed due to transient network/timeout errors.
        if (resolved == null && outcome.hadSearchError) {
            Timber.tag(LOG_TAG).d(
                "Transient search error for '%s' (%s); skipping negative cache",
                query.title,
                query.artists.joinToString(", "),
            )
            return null
        }

        val ttl = if (resolved != null) HIT_TTL_MS else MISS_TTL_MS
        val expiresAt = clock() + ttl
        synchronized(cacheLock) {
            memoryCache[query.hybridTrackKey] = CacheEntry(resolved, expiresAt)
        }
        runCatchingCancellable {
            dao?.upsertHybridTrackResolution(
                HybridTrackResolutionEntity(
                    hybridTrackKey = query.hybridTrackKey,
                    resolvedVideoId = resolved?.videoId,
                    resolvedIsVideo = resolved?.isVideo ?: false,
                    resolvedTitle = resolved?.matchedTitle,
                    resolvedDurationSec = resolved?.matchedDurationSec,
                    matchScore = resolved?.score ?: 0.0,
                    updatedAtMs = now,
                    expiresAtMs = expiresAt,
                ),
            )
        }
        return resolved
    }

    private suspend fun searchBestMatchOnYouTube(query: HybridTrackQuery): SearchOutcome {
        val artistSpec = buildExpectedArtistSpec(query.artists)
        if (artistSpec == null) {
            Timber.tag(LOG_TAG).d("Fail-closed: missing expected artist for hybrid track '%s'", query.title)
            return SearchOutcome(match = null, hadSearchError = false)
        }

        val cleanTitle = cleanTitleForSearch(query.title)
        if (cleanTitle.isBlank()) {
            return SearchOutcome(match = null, hadSearchError = false)
        }
        val cleanAlbum = query.albumTitle?.let { MetadataNormalization.normalizeTitle(it) }?.takeIf { it.isNotBlank() }
        val primaryArtist = artistSpec.primaryQueryName

        var hadSearchError = false
        val executedQueries = mutableListOf<String>()
        val rejectCounts = HashMap<RejectReason, Int>(5)

        fun recordRejects(counts: Map<RejectReason, Int>) {
            counts.forEach { (reason, count) ->
                rejectCounts[reason] = (rejectCounts[reason] ?: 0) + count
            }
        }

        // ── Pass 1 (FILTER_SONG): "$primaryArtist $cleanTitle" ───────────────────
        val pass1Query = "$primaryArtist $cleanTitle".trim()
        executedQueries += "SONG:$pass1Query"
        val pass1Result = runCatchingCancellable { searcher.searchSongs(pass1Query) }
        if (pass1Result.isFailure) hadSearchError = true
        val (pass1Best, pass1Rejects) =
            evaluateBatch(
                query = query,
                artistSpec = artistSpec,
                candidates = pass1Result.getOrDefault(emptyList()),
                isVideo = false,
            )
        recordRejects(pass1Rejects)

        if (pass1Best != null && isFastAcceptSong(pass1Best, query.expectedDurationMs)) {
            logAccepted(query, executedQueries, pass1Best, rejectCounts)
            return SearchOutcome(match = pass1Best.match, hadSearchError = false)
        }

        // ── Pass 2 (FILTER_SONG + Album Context): "$primaryArtist $cleanTitle $cleanAlbum" ──
        var bestSongEval: CandidateEvaluation? = pass1Best
        if (!cleanAlbum.isNullOrBlank()) {
            val pass2Query = "$primaryArtist $cleanTitle $cleanAlbum".trim()
            if (!pass2Query.equals(pass1Query, ignoreCase = true)) {
                executedQueries += "SONG_ALBUM:$pass2Query"
                val pass2Result = runCatchingCancellable { searcher.searchSongs(pass2Query) }
                if (pass2Result.isFailure) hadSearchError = true
                val (pass2Best, pass2Rejects) =
                    evaluateBatch(
                        query = query,
                        artistSpec = artistSpec,
                        candidates = pass2Result.getOrDefault(emptyList()),
                        isVideo = false,
                    )
                recordRejects(pass2Rejects)
                if (pass2Best != null && (bestSongEval == null || pass2Best.match!!.score > bestSongEval.match!!.score)) {
                    bestSongEval = pass2Best
                }
            }
        }

        if (bestSongEval?.match != null && bestSongEval.match.score >= SONG_MATCH_THRESHOLD) {
            logAccepted(query, executedQueries, bestSongEval, rejectCounts)
            return SearchOutcome(match = bestSongEval.match, hadSearchError = false)
        }

        // ── Pass 3 (FILTER_VIDEO fallback, strictly gated) ───────────────────────
        val videoQueries =
            buildList {
                val audioQuery =
                    if (cleanTitle.lowercase(Locale.ROOT).contains("audio")) {
                        "$primaryArtist $cleanTitle".trim()
                    } else {
                        "$primaryArtist $cleanTitle audio".trim()
                    }
                add(audioQuery)
                if (!cleanAlbum.isNullOrBlank()) {
                    val albumVideoQuery = "$primaryArtist $cleanTitle $cleanAlbum".trim()
                    if (none { it.equals(albumVideoQuery, ignoreCase = true) }) {
                        add(albumVideoQuery)
                    }
                }
                if (none { it.equals(pass1Query, ignoreCase = true) }) {
                    add(pass1Query)
                }
            }

        var bestVideoEval: CandidateEvaluation? = null
        for (vq in videoQueries) {
            executedQueries += "VIDEO:$vq"
            val videoResult = runCatchingCancellable { searcher.searchVideos(vq) }
            if (videoResult.isFailure) hadSearchError = true
            val (videoBest, videoRejects) =
                evaluateBatch(
                    query = query,
                    artistSpec = artistSpec,
                    candidates = videoResult.getOrDefault(emptyList()),
                    isVideo = true,
                )
            recordRejects(videoRejects)
            if (videoBest != null && (bestVideoEval == null || videoBest.match!!.score > bestVideoEval.match!!.score)) {
                bestVideoEval = videoBest
            }
            if (bestVideoEval?.match != null && bestVideoEval.match.score >= VIDEO_MATCH_THRESHOLD) {
                logAccepted(query, executedQueries, bestVideoEval, rejectCounts)
                return SearchOutcome(match = bestVideoEval.match, hadSearchError = false)
            }
        }

        Timber.tag(LOG_TAG).d(
            "REJECTED (fail-closed) '%s' by [%s] album='%s' dur=%ds | queries=%s | rejects=%s",
            query.title,
            query.artists.joinToString(", "),
            query.albumTitle.orEmpty(),
            query.durationSec,
            executedQueries.joinToString("; "),
            rejectCounts.entries.joinToString(",") { "${it.key.name.lowercase(Locale.ROOT)}=${it.value}" },
        )
        return SearchOutcome(match = null, hadSearchError = hadSearchError)
    }

    private fun isFastAcceptSong(
        eval: CandidateEvaluation,
        expectedDurationMs: Long,
    ): Boolean {
        val match = eval.match ?: return false
        if (match.score < SONG_FAST_ACCEPT_THRESHOLD) return false
        return eval.albumMatched ||
            expectedDurationMs <= 0L ||
            (eval.durationDiffMs != null && eval.durationDiffMs <= FAST_ACCEPT_DURATION_DIFF_MS)
    }

    private fun evaluateBatch(
        query: HybridTrackQuery,
        artistSpec: ExpectedArtistSpec,
        candidates: List<SongItem>,
        isVideo: Boolean,
    ): Pair<CandidateEvaluation?, Map<RejectReason, Int>> {
        if (candidates.isEmpty()) return null to emptyMap()
        val rejects = HashMap<RejectReason, Int>(5)
        var best: CandidateEvaluation? = null

        for (item in candidates) {
            val eval = evaluateCandidate(query, artistSpec, item, isVideo)
            if (eval.match == null) {
                eval.rejectReason?.let { reason ->
                    rejects[reason] = (rejects[reason] ?: 0) + 1
                }
                continue
            }
            if (best == null || eval.match.score > best.match!!.score) {
                best = eval
            }
        }
        return best to rejects
    }

    private fun evaluateCandidate(
        query: HybridTrackQuery,
        artistSpec: ExpectedArtistSpec,
        item: SongItem,
        isVideo: Boolean,
    ): CandidateEvaluation {
        if (item.id.isBlank() || item.title.isBlank()) {
            return CandidateEvaluation(rejectReason = RejectReason.TITLE)
        }

        // ── Hard Gate 1: Mandatory Artist Identity ──────────────────────────────
        val artistGate = evaluateArtistGate(artistSpec, item)
            ?: return CandidateEvaluation(rejectReason = RejectReason.ARTIST)

        // ── Hard Gate 2A: Raw Unwanted Variant Rejection (before tag stripping) ─
        if (hasDisallowedVariant(expectedRaw = query.title, candidateRaw = item.title)) {
            return CandidateEvaluation(rejectReason = RejectReason.VARIANT)
        }

        // ── Hard Gate 2B + 2C: Strict Title Fidelity (short-title safe) ─────────
        val titleScore =
            evaluateTitleGate(
                expectedRaw = query.title,
                candidateRaw = item.title,
                artistSpec = artistSpec,
                candidateArtists = item.artists.map { it.name },
                albumTitle = query.albumTitle,
            ) ?: return CandidateEvaluation(rejectReason = RejectReason.TITLE)

        // ── Hard Gate 3: Strict Duration Tolerance ──────────────────────────────
        val candDurationSec = item.duration
        val expectedMs = query.expectedDurationMs
        val durationDiffMs: Long? =
            if (expectedMs > 0L && candDurationSec != null && candDurationSec > 0) {
                abs(candDurationSec * 1_000L - expectedMs)
            } else {
                null
            }
        if (durationDiffMs != null) {
            val maxToleranceMs =
                if (isVideo) {
                    maxOf(VIDEO_MIN_DURATION_TOLERANCE_MS, expectedMs * VIDEO_DURATION_TOLERANCE_PERCENT / 100L)
                } else {
                    maxOf(SONG_MIN_DURATION_TOLERANCE_MS, expectedMs * SONG_DURATION_TOLERANCE_PERCENT / 100L)
                }
            if (durationDiffMs > maxToleranceMs) {
                return CandidateEvaluation(rejectReason = RejectReason.DURATION)
            }
        }

        val durationScore =
            when {
                durationDiffMs != null ->
                    when {
                        durationDiffMs <= 2_000L -> 1.0
                        durationDiffMs <= 4_000L -> 0.95
                        durationDiffMs <= 6_000L -> 0.85
                        durationDiffMs <= 8_000L -> 0.65
                        else -> 0.45
                    }
                expectedMs <= 0L -> 0.80
                else -> if (isVideo) 0.30 else 0.55
            }

        // ── Final Calibrated Score (computed strictly after all 3 Hard Gates) ───
        var finalScore = titleScore * 0.50 + artistGate.score * 0.32 + durationScore * 0.18

        val albumMatched =
            !query.albumTitle.isNullOrBlank() &&
                !item.album?.name.isNullOrBlank() &&
                MetadataNormalization.titlesMatchSafely(query.albumTitle, item.album!!.name)
        if (albumMatched) {
            finalScore += ALBUM_MATCH_BOOST
        }

        if (isVideo) {
            val lowerRaw = item.title.lowercase(Locale.ROOT)
            val hasOfficialAudioTag =
                lowerRaw.contains("official audio") ||
                    lowerRaw.contains("audio ufficiale") ||
                    lowerRaw.contains("visual")
            if (artistGate.isOfficialChannel || hasOfficialAudioTag) {
                finalScore += OFFICIAL_VIDEO_BOOST
            }
            if (durationDiffMs != null) {
                when {
                    durationDiffMs <= 4_000L -> finalScore += VIDEO_TIGHT_DURATION_BONUS
                    durationDiffMs <= 6_000L -> Unit
                    durationDiffMs <= 8_000L -> finalScore -= VIDEO_MEDIUM_DURATION_PENALTY
                    else -> finalScore -= VIDEO_WIDE_DURATION_PENALTY
                }
            }
        }

        finalScore = finalScore.coerceIn(0.0, 1.0)
        val threshold = if (isVideo) VIDEO_MATCH_THRESHOLD else SONG_MATCH_THRESHOLD
        if (finalScore < threshold) {
            return CandidateEvaluation(rejectReason = RejectReason.THRESHOLD)
        }

        return CandidateEvaluation(
            match =
                ResolvedYouTubeMatch(
                    videoId = item.id,
                    isVideo = isVideo,
                    matchedTitle = item.title,
                    matchedDurationSec = candDurationSec,
                    score = finalScore,
                ),
            albumMatched = albumMatched,
            durationDiffMs = durationDiffMs,
        )
    }

    private fun logAccepted(
        query: HybridTrackQuery,
        queries: List<String>,
        eval: CandidateEvaluation,
        rejects: Map<RejectReason, Int>,
    ) {
        val m = eval.match ?: return
        Timber.tag(LOG_TAG).d(
            "ACCEPTED '%s' -> id=%s isVideo=%b score=%.3f diffMs=%s albumMatch=%b matchedTitle='%s' | queries=%s | rejects=%s",
            query.title,
            m.videoId,
            m.isVideo,
            m.score,
            eval.durationDiffMs?.toString() ?: "n/a",
            eval.albumMatched,
            m.matchedTitle.orEmpty(),
            queries.joinToString("; "),
            rejects.entries.joinToString(",") { "${it.key.name.lowercase(Locale.ROOT)}=${it.value}" },
        )
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Result.failure(t)
        }

    companion object {
        private const val LOG_TAG = "VibraHybridMatch"
        const val HYBRID_MATCHER_VERSION = 2

        private const val MAX_CACHE_ENTRIES = 512
        private const val HIT_TTL_MS = 30L * 24L * 60L * 60L * 1_000L // 30 days
        private const val MISS_TTL_MS = 6L * 60L * 60L * 1_000L // 6 hours

        const val SONG_MATCH_THRESHOLD = 0.75
        const val SONG_FAST_ACCEPT_THRESHOLD = 0.82
        const val VIDEO_MATCH_THRESHOLD = 0.78

        private const val FAST_ACCEPT_DURATION_DIFF_MS = 5_000L
        private const val SONG_MIN_DURATION_TOLERANCE_MS = 7_000L
        private const val SONG_DURATION_TOLERANCE_PERCENT = 6L
        private const val VIDEO_MIN_DURATION_TOLERANCE_MS = 10_000L
        private const val VIDEO_DURATION_TOLERANCE_PERCENT = 8L

        private const val ALBUM_MATCH_BOOST = 0.06
        private const val OFFICIAL_VIDEO_BOOST = 0.05
        private const val VIDEO_TIGHT_DURATION_BONUS = 0.03
        private const val VIDEO_MEDIUM_DURATION_PENALTY = 0.05
        private const val VIDEO_WIDE_DURATION_PENALTY = 0.08

        private val NON_ALNUM_UNICODE = Regex("[^\\p{L}\\p{Nd}]+")
        private val MULTI_SPACE = Regex("\\s+")

        // Multi-artist delimiters: ',', '&', ';', ' / ', feat/ft/featuring/with/con, and ' x ' between >=2-char tokens.
        private val MULTI_ARTIST_SPLIT =
            Regex(
                """\s*(?:,|&|;|/|\bfeat\.?|\bft\.?|\bfeaturing\b|\bwith\b|\bcon\b)\s*""",
                RegexOption.IGNORE_CASE,
            )
        private val COLLAB_X_SPLIT = Regex("""(?<=\S{2})\s+[x×]\s+(?=\S{2})""", RegexOption.IGNORE_CASE)

        private val CHANNEL_TOPIC_SUFFIX = Regex("""\s*[-–—]\s*topic$""", RegexOption.IGNORE_CASE)
        private val CHANNEL_VEVO_SUFFIX = Regex("""(?:\s+|(?<=\S))vevo$""", RegexOption.IGNORE_CASE)
        private val CHANNEL_OFFICIAL_SUFFIX =
            Regex("""\s+official(?:\s+(?:channel|music|artist|vevo))?$""", RegexOption.IGNORE_CASE)
        private val CHANNEL_HARMLESS_TOKENS =
            setOf("music", "official", "topic", "vevo", "channel", "records", "tv")

        private val TITLE_ARTIST_PREFIX_SEPARATOR = Regex("""\s+(?:[-–—|])\s+|:\s+""")

        // Targeted harmless noise tags inside (...) or [...] — NEVER strips arbitrary parentheses like "r()t()nda" or "o()o".
        private val HARMLESS_PAREN_TAG =
            Regex(
                """\s*[\(\[]\s*(?:official(?:\s+music|\s+lyric)?\s*(?:video|audio|visualizer)|lyric\s+video|lyrics?|testo|visual(?:izer)?|audio(?:\s+ufficiale)?|video\s+ufficiale|prod\.?[^)\]]*|feat\.?[^)\]]*|ft\.?[^)\]]*|featuring[^)\]]*|with\s+[^)\]]*|con\s+[^)\]]*|explicit(?:\s+version)?|clean(?:\s+version)?|remaster(?:ed)?(?:\s+\d{4})?|album\s+version|single\s+version|radio\s+edit|hd|hq|4k)\s*[\)\]]""",
                RegexOption.IGNORE_CASE,
            )

        // Unparenthesized trailing feat/prod/official markers on BOTH expected and candidate titles.
        private val TRAILING_FEAT_OR_PROD =
            Regex(
                """\s+(?:feat\.?|ft\.?|featuring|prod\.?)\s+.*$""",
                RegexOption.IGNORE_CASE,
            )
        private val TRAILING_HYPHEN_NOISE =
            Regex(
                """\s*[-–—]\s*(?:official(?:\s+music|\s+lyric)?\s*(?:video|audio|visualizer)|audio(?:\s+ufficiale)?|video\s+ufficiale|lyric\s+video|visual(?:izer)?|prod\.?.*|remaster(?:ed)?(?:\s+\d{4})?)$""",
                RegexOption.IGNORE_CASE,
            )

        private val UNWANTED_VARIANT_PATTERNS: List<Regex> =
            listOf(
                "remix",
                "sped\\s+up",
                "speed\\s+up",
                "slowed",
                "reverb",
                "nightcore",
                "karaoke",
                "instrumental",
                "8d",
                "type\\s+beat",
                "cover",
                "tribute",
                "reaction",
                "interview",
                "live",
                "concert",
                "teaser",
                "trailer",
                "snippet",
                "mashup",
                "bass\\s+boosted",
                "tutorial",
                "piano\\s+version",
                "acoustic",
                "full\\s+album",
                "medley",
                "behind\\s+the\\s+scenes",
                "podcast",
                "unplugged",
            ).map { pattern -> Regex("""\b$pattern\b""", RegexOption.IGNORE_CASE) }

        /** Kana-safe Unicode normalization shared symmetrically across expected & candidate strings. */
        internal fun normalizeUnicode(raw: String): String {
            if (raw.isBlank()) return ""
            val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            val nfkd = Normalizer.normalize(nfkc, Normalizer.Form.NFKD)
            val stripped =
                buildString(nfkd.length) {
                    for (ch in nfkd) {
                        val keepKanaVoice = ch == '\u3099' || ch == '\u309A'
                        if (keepKanaVoice || Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                            append(ch)
                        }
                    }
                }
            return Normalizer
                .normalize(stripped, Normalizer.Form.NFC)
                .replace('$', 's')
                .replace('&', ' ')
                .lowercase(Locale.ROOT)
                .replace(NON_ALNUM_UNICODE, " ")
                .replace(MULTI_SPACE, " ")
                .trim()
        }

        /** Raw diacritic-stripped lowercase string keeping word boundaries intact for variant checks. */
        private fun normalizeForVariantCheck(raw: String): String {
            if (raw.isBlank()) return ""
            val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            val nfkd = Normalizer.normalize(nfkc, Normalizer.Form.NFKD)
            val stripped =
                buildString(nfkd.length) {
                    for (ch in nfkd) {
                        val keepKanaVoice = ch == '\u3099' || ch == '\u309A'
                        if (keepKanaVoice || Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                            append(ch)
                        }
                    }
                }
            return Normalizer.normalize(stripped, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        }

        private fun tokensOf(normalized: String): List<String> =
            if (normalized.isEmpty()) emptyList() else normalized.split(' ').filter { it.isNotEmpty() }

        private fun stripChannelSuffixes(raw: String): Pair<String, Boolean> {
            var s = raw.trim()
            var official = false
            if (CHANNEL_TOPIC_SUFFIX.containsMatchIn(s)) {
                s = CHANNEL_TOPIC_SUFFIX.replace(s, "")
                official = true
            }
            if (CHANNEL_VEVO_SUFFIX.containsMatchIn(s)) {
                s = CHANNEL_VEVO_SUFFIX.replace(s, "")
                official = true
            }
            if (CHANNEL_OFFICIAL_SUFFIX.containsMatchIn(s)) {
                s = CHANNEL_OFFICIAL_SUFFIX.replace(s, "")
                official = true
            }
            return s.trim() to official
        }

        private fun splitArtistSegments(raw: String): List<String> {
            val cleaned = stripChannelSuffixes(raw).first
            if (cleaned.isBlank()) return emptyList()
            val primaryParts = MULTI_ARTIST_SPLIT.split(cleaned)
            val out = mutableListOf<String>()
            for (part in primaryParts) {
                val subParts = COLLAB_X_SPLIT.split(part)
                for (sp in subParts) {
                    val trimmed = sp.trim()
                    if (trimmed.isNotEmpty()) out += trimmed
                }
            }
            return out
        }

        private fun buildExpectedArtistSpec(artists: List<String>): ExpectedArtistSpec? {
            val nonBlank = artists.map { it.trim() }.filter { it.isNotEmpty() }
            if (nonBlank.isEmpty()) return null

            val splitAll = nonBlank.flatMap(::splitArtistSegments)
            val primaryQueryName = splitAll.firstOrNull() ?: nonBlank.first()
            val primaryNormalized = normalizeUnicode(primaryQueryName)
            if (primaryNormalized.isEmpty()) return null

            val allNorm = LinkedHashSet<String>()
            allNorm += primaryNormalized
            splitAll.map(::normalizeUnicode).filterTo(allNorm) { it.isNotEmpty() }
            nonBlank.map { normalizeUnicode(stripChannelSuffixes(it).first) }.filterTo(allNorm) { it.isNotEmpty() }

            return ExpectedArtistSpec(
                primaryQueryName = primaryQueryName,
                primaryNormalized = primaryNormalized,
                allNormalized = allNorm.toList(),
            )
        }

        private fun artistSegmentMatches(
            expectedNorm: String,
            candidateNorm: String,
        ): Boolean {
            if (expectedNorm.isEmpty() || candidateNorm.isEmpty()) return false
            if (expectedNorm == candidateNorm) return true
            val compactExp = expectedNorm.replace(" ", "")
            val compactCand = candidateNorm.replace(" ", "")
            if (compactExp.length >= 4 && compactExp == compactCand) return true

            val expTokens = tokensOf(expectedNorm)
            val candTokens = tokensOf(candidateNorm)
            if (expTokens.isEmpty() || candTokens.isEmpty()) return false

            // Single-token expected artist: short tokens (<= 3 chars, e.g. "SZA", "J") require exact equality above;
            // longer tokens allow only harmless channel suffixes (e.g. "thasup music").
            if (expTokens.size == 1) {
                val single = expTokens[0]
                if (single.length <= 3) return false
                val candSet = candTokens.toSet()
                if (single !in candSet) return false
                val extras = candSet - single
                return extras.isNotEmpty() && extras.all { it in CHANNEL_HARMLESS_TOKENS }
            }

            // Multi-token expected artist: require full coverage of all significant tokens (>= 2 chars).
            val significant = expTokens.filter { it.length >= 2 }.ifEmpty { expTokens }
            val candSet = candTokens.toSet()
            return significant.all { it in candSet }
        }

        private fun extractTitlePrefix(rawTitle: String): String? {
            val match = TITLE_ARTIST_PREFIX_SEPARATOR.find(rawTitle) ?: return null
            val prefix = rawTitle.substring(0, match.range.first).trim()
            val rest = rawTitle.substring(match.range.last + 1).trim()
            if (prefix.isEmpty() || rest.isEmpty()) return null
            return prefix
        }

        private fun evaluateArtistGate(
            spec: ExpectedArtistSpec,
            item: SongItem,
        ): ArtistGateResult? {
            var isOfficialChannel = false
            val candidateChannelSegments = mutableListOf<String>()
            for (artist in item.artists) {
                val (cleanName, official) = stripChannelSuffixes(artist.name)
                if (official) isOfficialChannel = true
                if (cleanName.isNotEmpty()) {
                    val normFull = normalizeUnicode(cleanName)
                    if (normFull.isNotEmpty()) candidateChannelSegments += normFull
                    splitArtistSegments(cleanName).map(::normalizeUnicode).filterTo(candidateChannelSegments) { it.isNotEmpty() }
                }
            }
            val uniqueChannelSegments = candidateChannelSegments.distinct()

            // 1. Primary artist match in candidate artists / channel
            if (uniqueChannelSegments.any { cand -> artistSegmentMatches(spec.primaryNormalized, cand) }) {
                return ArtistGateResult(
                    score = 1.0,
                    matchedViaTitlePrefix = false,
                    isOfficialChannel = isOfficialChannel,
                )
            }

            // 2. Co-artist / collaborative lead match in candidate artists / channel (e.g. Mara Sattei on Casa Gospel)
            val coArtists = spec.allNormalized.drop(1)
            if (coArtists.any { exp -> uniqueChannelSegments.any { cand -> artistSegmentMatches(exp, cand) } }) {
                return ArtistGateResult(
                    score = 0.94,
                    matchedViaTitlePrefix = false,
                    isOfficialChannel = isOfficialChannel,
                )
            }

            // 3. Video title artist prefix (e.g. "thasup - Titolo (Official Audio)", "thasup, Mara Sattei - Titolo")
            val rawPrefix = extractTitlePrefix(item.title)
            if (rawPrefix != null) {
                val prefixSegments =
                    buildList {
                        val normFull = normalizeUnicode(stripChannelSuffixes(rawPrefix).first)
                        if (normFull.isNotEmpty()) add(normFull)
                        splitArtistSegments(rawPrefix).map(::normalizeUnicode).filterTo(this) { it.isNotEmpty() }
                    }.distinct()
                val matchesPrimaryPrefix = prefixSegments.any { cand -> artistSegmentMatches(spec.primaryNormalized, cand) }
                val matchesCoPrefix = coArtists.any { exp -> prefixSegments.any { cand -> artistSegmentMatches(exp, cand) } }
                if (matchesPrimaryPrefix || matchesCoPrefix) {
                    return ArtistGateResult(
                        score = if (matchesPrimaryPrefix) 0.94 else 0.92,
                        matchedViaTitlePrefix = true,
                        isOfficialChannel = isOfficialChannel,
                    )
                }
            }

            return null
        }

        internal fun hasDisallowedVariant(
            expectedRaw: String,
            candidateRaw: String,
        ): Boolean {
            val expCheck = normalizeForVariantCheck(expectedRaw)
            val candCheck = normalizeForVariantCheck(candidateRaw)
            return UNWANTED_VARIANT_PATTERNS.any { regex ->
                regex.containsMatchIn(candCheck) && !regex.containsMatchIn(expCheck)
            }
        }

        private fun cleanTitleCore(raw: String): String {
            var s = raw.trim()
            var prev: String
            do {
                prev = s
                s = HARMLESS_PAREN_TAG.replace(s, " ").trim()
                s = TRAILING_HYPHEN_NOISE.replace(s, "").trim()
                s = TRAILING_FEAT_OR_PROD.replace(s, "").trim()
            } while (s != prev)
            return s.trim()
        }

        private fun cleanTitleForSearch(raw: String): String {
            val core = cleanTitleCore(raw)
            return MULTI_SPACE.replace(core, " ").trim()
        }

        private fun stripMatchingArtistPrefix(
            candidateRaw: String,
            artistSpec: ExpectedArtistSpec,
            candidateArtists: List<String>,
        ): String {
            val match = TITLE_ARTIST_PREFIX_SEPARATOR.find(candidateRaw) ?: return candidateRaw
            val prefix = candidateRaw.substring(0, match.range.first).trim()
            val rest = candidateRaw.substring(match.range.last + 1).trim()
            if (prefix.isEmpty() || rest.isEmpty()) return candidateRaw

            val prefixSegments =
                buildList {
                    val normFull = normalizeUnicode(stripChannelSuffixes(prefix).first)
                    if (normFull.isNotEmpty()) add(normFull)
                    splitArtistSegments(prefix).map(::normalizeUnicode).filterTo(this) { it.isNotEmpty() }
                }.distinct()

            val knownArtists =
                buildList {
                    addAll(artistSpec.allNormalized)
                    for (ca in candidateArtists) {
                        val cleaned = stripChannelSuffixes(ca).first
                        val nf = normalizeUnicode(cleaned)
                        if (nf.isNotEmpty()) add(nf)
                        splitArtistSegments(cleaned).map(::normalizeUnicode).filterTo(this) { it.isNotEmpty() }
                    }
                }.distinct()

            val prefixIsArtist =
                prefixSegments.any { seg ->
                    knownArtists.any { known -> artistSegmentMatches(known, seg) || artistSegmentMatches(seg, known) }
                }
            return if (prefixIsArtist) rest else candidateRaw
        }

        private fun stripMatchingAlbumSuffix(
            cleanedCandidate: String,
            albumTitle: String?,
        ): String {
            if (albumTitle.isNullOrBlank()) return cleanedCandidate
            val normAlbum = normalizeUnicode(MetadataNormalization.normalizeTitle(albumTitle))
            if (normAlbum.isEmpty()) return cleanedCandidate

            var s = cleanedCandidate.trim()
            // Trailing "(Album Title)" or "[from Album Title]"
            val parenMatch = Regex("""\s*[\(\[]\s*(?:from\s+)?([^)\]]+)\s*[\)\]]\s*$""", RegexOption.IGNORE_CASE).find(s)
            if (parenMatch != null) {
                val innerNorm = normalizeUnicode(parenMatch.groupValues[1])
                if (innerNorm == normAlbum) {
                    val stripped = s.substring(0, parenMatch.range.first).trim()
                    if (stripped.isNotEmpty()) s = stripped
                }
            }
            // Trailing " - Album Title"
            val dashMatch = Regex("""\s*[-–—]\s*(.+)$""").find(s)
            if (dashMatch != null) {
                val tailNorm = normalizeUnicode(dashMatch.groupValues[1])
                if (tailNorm == normAlbum) {
                    val stripped = s.substring(0, dashMatch.range.first).trim()
                    if (stripped.isNotEmpty()) s = stripped
                }
            }
            return s
        }

        private fun evaluateTitleGate(
            expectedRaw: String,
            candidateRaw: String,
            artistSpec: ExpectedArtistSpec,
            candidateArtists: List<String>,
            albumTitle: String?,
        ): Double? {
            val cleanedExp = cleanTitleCore(expectedRaw)
            val candNoPrefix = stripMatchingArtistPrefix(candidateRaw, artistSpec, candidateArtists)
            val cleanedCandNoNoise = cleanTitleCore(candNoPrefix)
            val cleanedCand = stripMatchingAlbumSuffix(cleanedCandNoNoise, albumTitle)

            val expNorm = normalizeUnicode(cleanedExp)
            val candNorm = normalizeUnicode(cleanedCand)
            if (expNorm.isEmpty() || candNorm.isEmpty()) return null

            val expTokens = tokensOf(expNorm)
            val candTokens = tokensOf(candNorm)
            if (expTokens.isEmpty() || candTokens.isEmpty()) return null

            if (expNorm == candNorm || expTokens == candTokens) return 1.0

            val expCompact = expNorm.replace(" ", "")
            val candCompact = candNorm.replace(" ", "")
            if (expCompact.length >= 4 && expCompact == candCompact) return 1.0

            // Short titles (1-2 tokens): STRICT match only (never .toSet() and never substring/partial!)
            if (expTokens.size <= 2) {
                return null
            }

            // Titles with >= 3 tokens: require high multiset token recall & precision
            val expCounts = expTokens.groupingBy { it }.eachCount()
            val candCounts = candTokens.groupingBy { it }.eachCount()
            var overlap = 0
            for ((tok, cnt) in expCounts) {
                overlap += minOf(cnt, candCounts[tok] ?: 0)
            }
            val recall = overlap.toDouble() / expTokens.size.toDouble()
            val precision = overlap.toDouble() / candTokens.size.toDouble()
            if (recall < 0.80 || precision < 0.75) return null

            val tokenF1 = (2.0 * precision * recall) / (precision + recall)
            val bigramDice = diceBigrams(expNorm, candNorm)
            return (0.65 * tokenF1 + 0.35 * bigramDice).coerceIn(0.0, 1.0)
        }

        private fun diceBigrams(a: String, b: String): Double {
            if (a == b) return 1.0
            if (a.length < 2 || b.length < 2) return 0.0
            val ba = a.windowed(2).toSet()
            val bb = b.windowed(2).toSet()
            val inter = ba.count { it in bb }
            return (2.0 * inter) / (ba.size + bb.size)
        }
    }
}
