/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import app.vibra.algo.db.AlgoDao
import app.vibra.algo.db.AlgoSongFeature
import app.vibra.algo.features.FeatureSource
import app.vibra.algo.features.FeatureStatus
import app.vibra.algo.features.LocalAudioFeatures
import app.vibra.dj.analysis.LyricsVocalPrior
import app.vibra.dj.analysis.VocalPrior
import app.vibra.dj.db.DjTrackProfileDao
import app.vibra.dj.db.DjTrackProfileEntity
import app.vibra.dj.db.DjTrackProfileMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Decodes and analyzes musical context windows (up to 60 s tail of outgoing track, 45 s head
 * of incoming track) using Media3's [StreamingWindowExtractor] + single-pass
 * [app.vibra.dj.analysis.TrackContextStreamAnalyzer] (`<= 512 KB` peak RAM).
 *
 * Caching hierarchy:
 * - L1: bounded in-memory [LruCache] (`64` window entries, `< 0.1 ms`).
 * - L2: Room DB `dj_track_profile` (`v43`, `< 1 ms` warm lookup, capped at `10,000` rows).
 * - Cold decode: serialized on `Dispatchers.Default.limitedParallelism(1)` so analysis never
 *   causes multi-core spikes. Incomplete/cache-truncated windows are NEVER persisted.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@UnstableApi
class AudioWindowDecoder(
    private val context: Context,
    private val downloadCache: Cache,
    private val playerCache: Cache,
    private val djDao: DjTrackProfileDao? = null,
    private val algoDao: AlgoDao? = null,
    private val lyricsLookup: (suspend (String) -> String?)? = null,
    private val onAlgoFeaturesUpdated: ((String) -> Unit)? = null,
) {
    private val cache = LruCache<String, TrackWindowAnalysis>(64)
    private val analysisDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val dbWriteCounter = AtomicInteger(0)

    suspend fun analyzeTail(
        mediaId: String,
        uri: Uri?,
        durationMs: Long,
        skipRanges: List<LongRange> = emptyList(),
    ): TrackWindowAnalysis? {
        if (durationMs < MIN_ANALYZABLE_DURATION_MS) return null
        val key = "$mediaId:tail"
        synchronized(cache) { cache.get(key) }?.let { return it }

        // L2 Room DB warm lookup (< 1 ms).
        val dao = djDao
        if (dao != null) {
            val cachedEntity = runCatching { withContext(Dispatchers.IO) { dao.get(mediaId) } }.getOrNull()
            val mapped = cachedEntity?.let { DjTrackProfileMapper.toTailAnalysis(it) }
            if (mapped != null) {
                synchronized(cache) { cache.put(key, mapped) }
                return mapped
            }
        }

        val vocalPrior = resolveVocalPrior(mediaId, durationMs, skipRanges)
        val backingCache = pickCacheForMedia(mediaId)
        val fullWindowMs = TAIL_WINDOW_MS.coerceAtMost(durationMs)
        var result =
            extractTailWindow(
                cache = backingCache,
                mediaId = mediaId,
                uri = uri,
                durationMs = durationMs,
                windowMs = fullWindowMs,
                vocalPrior = vocalPrior,
            )

        // Streaming seek fallback: if the user scrubbed near the end of an uncached stream,
        // `duration - 60 s` is a cache hole while the final 18-30 s ARE cached by ExoPlayer.
        // Fall back to shorter cached tail windows so Auto DJ still gets real BPM/energy/vocals!
        if (result == null && fullWindowMs > 30_000L) {
            for (fallbackWindowMs in longArrayOf(30_000L, 18_000L)) {
                if (fallbackWindowMs >= durationMs) continue
                val partial =
                    extractTailWindow(
                        cache = backingCache,
                        mediaId = mediaId,
                        uri = uri,
                        durationMs = durationMs,
                        windowMs = fallbackWindowMs,
                        vocalPrior = vocalPrior,
                    )
                if (partial != null) {
                    // Never persist a shortened fallback window as a complete 60 s profile.
                    result = partial.copy(isCompleteWindow = false)
                    break
                }
            }
        }

        if (result != null && result.isCompleteWindow) {
            synchronized(cache) { cache.put(key, result) }
            persistProfile(mediaId = mediaId, durationMs = durationMs, tail = result, head = null)
        }
        return result
    }

    private suspend fun extractTailWindow(
        cache: Cache?,
        mediaId: String,
        uri: Uri?,
        durationMs: Long,
        windowMs: Long,
        vocalPrior: VocalPrior?,
    ): TrackWindowAnalysis? {
        val startMs = (durationMs - windowMs).coerceAtLeast(0L)
        return withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
            withContext(analysisDispatcher) {
                val ctx = currentCoroutineContext()
                StreamingWindowExtractor.extractAndAnalyze(
                    context = context,
                    cache = cache,
                    mediaId = mediaId,
                    uri = uri,
                    startMs = startMs,
                    windowMs = windowMs,
                    totalDurationMs = durationMs,
                    isTail = true,
                    vocalPrior = vocalPrior,
                    isCancelled = { !ctx.isActive },
                )
            }
        }
    }

    suspend fun analyzeHead(
        mediaId: String,
        uri: Uri?,
        durationMs: Long? = null,
        skipRanges: List<LongRange> = emptyList(),
    ): TrackWindowAnalysis? {
        val key = "$mediaId:head"
        synchronized(cache) { cache.get(key) }?.let { return it }

        // L2 Room DB warm lookup (< 1 ms).
        val dao = djDao
        if (dao != null) {
            val cachedEntity = runCatching { withContext(Dispatchers.IO) { dao.get(mediaId) } }.getOrNull()
            val mapped = cachedEntity?.let { DjTrackProfileMapper.toHeadAnalysis(it) }
            if (mapped != null) {
                synchronized(cache) { cache.put(key, mapped) }
                return mapped
            }
        }

        val vocalPrior = resolveVocalPrior(mediaId, durationMs, skipRanges)
        val windowMs =
            if (durationMs != null && durationMs > 0L) {
                HEAD_WINDOW_MS.coerceAtMost(durationMs)
            } else {
                HEAD_WINDOW_MS
            }
        val result =
            withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                withContext(analysisDispatcher) {
                    val ctx = currentCoroutineContext()
                    StreamingWindowExtractor.extractAndAnalyze(
                        context = context,
                        cache = pickCacheForMedia(mediaId),
                        mediaId = mediaId,
                        uri = uri,
                        startMs = 0L,
                        windowMs = windowMs,
                        totalDurationMs = durationMs,
                        isTail = false,
                        vocalPrior = vocalPrior,
                        isCancelled = { !ctx.isActive },
                    )
                }
            }

        if (result != null && result.isCompleteWindow) {
            synchronized(cache) { cache.put(key, result) }
            persistProfile(mediaId = mediaId, durationMs = durationMs ?: 0L, tail = null, head = result)
        }
        return result
    }

    /**
     * Zero-network background helper for personalization: analyzes a track's head window ONLY if
     * it is already cached on disk or local, populating `dj_track_profile` and `algo_song_feature`
     * with real BPM and psychoacoustic energy even when Auto DJ is disabled.
     */
    suspend fun analyzeForAlgoIfCached(
        mediaId: String,
        uri: Uri?,
        durationMs: Long?,
    ) {
        if (durationMs != null && durationMs > 0L && durationMs < MIN_ANALYZABLE_DURATION_MS) return
        val dao = djDao
        if (dao != null) {
            val existing = runCatching { withContext(Dispatchers.IO) { dao.get(mediaId) } }.getOrNull()
            if (existing != null) {
                runCatching {
                    withContext(Dispatchers.IO) { writeBackAlgoFeatures(mediaId, existing, System.currentTimeMillis()) }
                }
                return
            }
        }
        val isLocal = uri?.scheme.equals("file", ignoreCase = true) || uri?.scheme.equals("content", ignoreCase = true)
        if (!isLocal && pickCacheForMedia(mediaId) == null) return
        analyzeHead(mediaId = mediaId, uri = if (isLocal) uri else null, durationMs = durationMs)
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }

    private suspend fun resolveVocalPrior(
        mediaId: String,
        durationMs: Long?,
        skipRanges: List<LongRange>,
    ): VocalPrior? {
        val lyricsText =
            lyricsLookup?.let { lookup ->
                runCatching { withContext(Dispatchers.IO) { lookup(mediaId) } }.getOrNull()
            }
        if (lyricsText.isNullOrBlank() && skipRanges.isEmpty()) return null
        return LyricsVocalPrior.parse(lyricsText, durationMs, skipRanges)
    }

    private suspend fun persistProfile(
        mediaId: String,
        durationMs: Long,
        tail: TrackWindowAnalysis?,
        head: TrackWindowAnalysis?,
    ) {
        val dao = djDao ?: return
        runCatching {
            withContext(Dispatchers.IO) {
                val nowMs = System.currentTimeMillis()
                val existing = dao.get(mediaId)
                val merged =
                    DjTrackProfileMapper.merge(
                        mediaId = mediaId,
                        durationMs = durationMs,
                        nowMs = nowMs,
                        existing = existing,
                        tail = tail,
                        head = head,
                    )
                dao.upsert(merged)
                if (dbWriteCounter.incrementAndGet() % TRIM_INTERVAL == 0) {
                    dao.trimToLimit(DjTrackProfileEntity.MAX_CACHED_PROFILES)
                }
                writeBackAlgoFeatures(mediaId, merged, nowMs)
            }
        }.onFailure { t ->
            Timber.tag(TAG).d(t, "Failed to persist dj_track_profile for mediaId=%s", mediaId)
        }
    }

    /**
     * Zero-cost personalization upgrade: writes real on-device BPM, psychoacoustic energy, and
     * LUFS into `algo_song_feature` under [FeatureSource.LOCAL_AUDIO], preserving existing MBID
     * and source flags, and invalidates the feature store cache.
     */
    private suspend fun writeBackAlgoFeatures(
        mediaId: String,
        profile: DjTrackProfileEntity,
        nowMs: Long,
    ) {
        val aDao = algoDao ?: return
        val estimate = LocalAudioFeatures.fromDjProfile(profile)
        val bpm = estimate.bpm?.toDouble()
        val energy = estimate.energy?.toDouble()
        val loudness = estimate.loudnessDb?.toDouble()
        if (bpm == null && energy == null && loudness == null) return

        val existing = aDao.features(listOf(mediaId)).firstOrNull()
        val updated =
            if (existing != null) {
                val alreadyLocal = (existing.sources and FeatureSource.LOCAL_AUDIO) != 0
                if (alreadyLocal && existing.bpm != null && existing.energy != null) return
                existing.copy(
                    bpm = bpm ?: existing.bpm,
                    energy = energy ?: existing.energy,
                    loudness = loudness ?: existing.loudness,
                    sources = existing.sources or FeatureSource.LOCAL_AUDIO,
                    status = FeatureStatus.FOUND,
                    fetchedAt = if (existing.fetchedAt > 0L) existing.fetchedAt else nowMs,
                )
            } else {
                AlgoSongFeature(
                    songId = mediaId,
                    energy = energy,
                    bpm = bpm,
                    loudness = loudness,
                    mbid = null,
                    sources = FeatureSource.LOCAL_AUDIO,
                    status = FeatureStatus.FOUND,
                    fetchedAt = nowMs,
                )
            }
        aDao.upsertFeature(updated)
        onAlgoFeaturesUpdated?.invoke(mediaId)
    }

    private fun pickCacheForMedia(mediaId: String): Cache? {
        if (runCatching { downloadCache.getCachedSpans(mediaId).isNotEmpty() }.getOrDefault(false)) {
            return downloadCache
        }
        if (runCatching { playerCache.getCachedSpans(mediaId).isNotEmpty() }.getOrDefault(false)) {
            return playerCache
        }
        return null
    }

    companion object {
        private const val TAG = "AudioWindowDecoder"
        const val TAIL_WINDOW_MS = 60_000L
        const val HEAD_WINDOW_MS = 45_000L
        private const val MIN_ANALYZABLE_DURATION_MS = 15_000L
        private const val ANALYSIS_TIMEOUT_MS = 4_500L
        private const val TRIM_INTERVAL = 32

        /** Finds the first 100 ms window exceeding -34 dBFS (~0.02 RMS). */
        internal fun findFirstAudibleMs(samples: FloatArray, sampleRate: Int): Long {
            val block = (sampleRate / 10).coerceAtLeast(1)
            val blocks = samples.size / block
            for (b in 0 until blocks) {
                val rms = blockRms(samples, b * block, block)
                if (rms >= 0.02) return b * 100L
            }
            return 0L
        }

        /** Finds where the trailing fade-out drops below -30 dBFS (~0.03 RMS) and stays quiet. */
        internal fun findTailQuietStartMs(samples: FloatArray, sampleRate: Int): Long? {
            val block = (sampleRate / 10).coerceAtLeast(1)
            val blocks = samples.size / block
            if (blocks < 20) return null
            var lastLoudBlock = blocks - 1
            while (lastLoudBlock > 0 && blockRms(samples, lastLoudBlock * block, block) < 0.03) {
                lastLoudBlock--
            }
            val quietTailBlocks = (blocks - 1) - lastLoudBlock
            return if (quietTailBlocks >= 15) (lastLoudBlock + 1) * 100L else null
        }

        private fun blockRms(samples: FloatArray, start: Int, count: Int): Double {
            var sum = 0.0
            val end = min(samples.size, start + count)
            for (i in start until end) {
                val v = samples[i].toDouble()
                sum += v * v
            }
            return sqrt(sum / max(1, end - start))
        }
    }
}
