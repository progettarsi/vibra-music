/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import android.content.Context
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import app.vibra.dj.analysis.BeatAnalyzer
import app.vibra.dj.analysis.BeatGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Decodes short audio windows (tail of outgoing track, head of incoming track) from local files
 * or Media3 caches using [MediaExtractor] + [MediaCodec], runs [BeatAnalyzer] and energy-based
 * silence/fade detection, and memoizes results in a bounded [LruCache].
 *
 * Strictly read-only on caches: if the requested bytes are not yet cached locally, analysis
 * returns `null` quickly so playback is never stalled or starved of I/O.
 */
@UnstableApi
class AudioWindowDecoder(
    private val context: Context,
    private val downloadCache: Cache,
    private val playerCache: Cache,
) {
    private val cache = LruCache<String, TrackWindowAnalysis>(32)

    suspend fun analyzeTail(
        mediaId: String,
        uri: Uri?,
        durationMs: Long,
    ): TrackWindowAnalysis? {
        if (durationMs < MIN_ANALYZABLE_DURATION_MS) return null
        val key = "$mediaId:tail"
        synchronized(cache) { cache.get(key) }?.let { return it }

        val windowMs = TAIL_WINDOW_MS.coerceAtMost(durationMs)
        val startMs = (durationMs - windowMs).coerceAtLeast(0L)
        val result =
            withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                withContext(Dispatchers.Default) {
                    decodeAndAnalyze(
                        mediaId = mediaId,
                        uri = uri,
                        startMs = startMs,
                        windowMs = windowMs,
                        isTail = true,
                    )
                }
            }
        if (result != null) {
            synchronized(cache) { cache.put(key, result) }
        }
        return result
    }

    suspend fun analyzeHead(
        mediaId: String,
        uri: Uri?,
    ): TrackWindowAnalysis? {
        val key = "$mediaId:head"
        synchronized(cache) { cache.get(key) }?.let { return it }

        val result =
            withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                withContext(Dispatchers.Default) {
                    decodeAndAnalyze(
                        mediaId = mediaId,
                        uri = uri,
                        startMs = 0L,
                        windowMs = HEAD_WINDOW_MS,
                        isTail = false,
                    )
                }
            }
        if (result != null) {
            synchronized(cache) { cache.put(key, result) }
        }
        return result
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }

    private fun decodeAndAnalyze(
        mediaId: String,
        uri: Uri?,
        startMs: Long,
        windowMs: Long,
        isTail: Boolean,
    ): TrackWindowAnalysis? {
        val decoded = decodeWindowToMono(mediaId, uri, startMs, windowMs) ?: return null
        val samples = decoded.samples
        val sr = decoded.sampleRate
        if (samples.size < sr * 3) return null

        val rawGrid = runCatching { BeatAnalyzer.analyze(samples, sr) }.getOrNull()
        val shiftedGrid = rawGrid?.shiftBy(decoded.actualStartUs / 1_000_000.0)

        val actualStartMs = decoded.actualStartUs / 1_000L
        val firstAudibleMs =
            if (!isTail) {
                findFirstAudibleMs(samples, sr) + actualStartMs
            } else {
                0L
            }
        val tailQuietStartMs =
            if (isTail) {
                findTailQuietStartMs(samples, sr)?.let { it + actualStartMs }
            } else {
                null
            }

        return TrackWindowAnalysis(
            beatGrid = shiftedGrid,
            firstAudibleMs = firstAudibleMs,
            tailQuietStartMs = tailQuietStartMs,
        )
    }

    private data class DecodedMono(
        val samples: FloatArray,
        val sampleRate: Int,
        val actualStartUs: Long,
    )

    private fun decodeWindowToMono(
        mediaId: String,
        uri: Uri?,
        startMs: Long,
        windowMs: Long,
    ): DecodedMono? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var cacheSource: CacheMediaDataSource? = null
        try {
            val configured =
                when {
                    uri != null && (uri.scheme == "file" || uri.scheme == "content") -> {
                        extractor.setDataSource(context, uri, null)
                        true
                    }
                    else -> {
                        val backingCache = pickCacheForMedia(mediaId) ?: return null
                        cacheSource = CacheMediaDataSource(backingCache, mediaId)
                        if (cacheSource.size <= 0L) return null
                        extractor.setDataSource(cacheSource)
                        true
                    }
                }
            if (!configured) return null

            val audioTrack = selectAudioTrack(extractor) ?: return null
            extractor.selectTrack(audioTrack.index)
            val format = audioTrack.format
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val srcSampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            val decimation = max(1, (srcSampleRate / TARGET_SAMPLE_RATE.toDouble()).roundToInt())
            val outSampleRate = srcSampleRate / decimation

            val startUs = startMs * 1_000L
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }
            val endUs = (startMs + windowMs) * 1_000L

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val maxSamples = ((windowMs / 1000.0 + 2.0) * outSampleRate).toInt().coerceAtMost(MAX_MONO_SAMPLES)
            val out = FloatArray(maxSamples)
            var outLen = 0
            var firstPresentationUs = -1L
            var inputDone = false
            var outputDone = false
            var decimationPhase = 0
            var decimationAcc = 0f
            val info = MediaCodec.BufferInfo()
            var emptyPolls = 0

            while (!outputDone && outLen < maxSamples && emptyPolls < 40) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                            if (pts > endUs) {
                                inputDone = true
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                if (outIdx >= 0) {
                    emptyPolls = 0
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        if (firstPresentationUs < 0L) {
                            firstPresentationUs = info.presentationTimeUs.coerceAtLeast(0L)
                        }
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val shorts = outBuf.asShortBuffer()
                        val frames = shorts.remaining() / srcChannels
                        for (f in 0 until frames) {
                            var monoSum = 0f
                            for (c in 0 until srcChannels) {
                                monoSum += shorts.get()
                            }
                            val mono = (monoSum / srcChannels) / 32768f
                            decimationAcc += mono
                            decimationPhase++
                            if (decimationPhase >= decimation) {
                                if (outLen < maxSamples) {
                                    out[outLen++] = decimationAcc / decimation
                                }
                                decimationAcc = 0f
                                decimationPhase = 0
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || info.presentationTimeUs >= endUs) {
                        outputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    emptyPolls++
                }
            }

            if (outLen < outSampleRate * 3) return null
            return DecodedMono(
                samples = if (outLen == out.size) out else out.copyOf(outLen),
                sampleRate = outSampleRate,
                actualStartUs = if (firstPresentationUs >= 0L) firstPresentationUs else startUs,
            )
        } catch (t: Throwable) {
            Timber.tag(TAG).d(t, "Auto DJ window decode skipped for mediaId=%s", mediaId)
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { cacheSource?.close() }
        }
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

    private data class AudioTrackInfo(val index: Int, val format: MediaFormat)

    private fun selectAudioTrack(extractor: MediaExtractor): AudioTrackInfo? {
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return AudioTrackInfo(i, fmt)
        }
        return null
    }

    /**
     * Read-only [MediaDataSource] backed strictly by already-cached spans in a Media3 [Cache].
     * Never opens an upstream network connection.
     */
    private class CacheMediaDataSource(
        private val cache: Cache,
        private val cacheKey: String,
    ) : MediaDataSource() {
        private val contentLength: Long =
            runCatching {
                val metaLen = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
                if (metaLen != C.LENGTH_UNSET.toLong() && metaLen > 0L) {
                    metaLen
                } else {
                    cache.getCachedSpans(cacheKey).maxOfOrNull { it.position + it.length } ?: 0L
                }
            }.getOrDefault(0L)

        override fun getSize(): Long = contentLength

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= contentLength || size <= 0) return -1
            val toRead = min(size.toLong(), contentLength - position).toInt()
            val ds =
                CacheDataSource.Factory()
                    .setCache(cache)
                    .setUpstreamDataSourceFactory(null)
                    .setCacheWriteDataSinkFactory(null)
                    .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
                    .createDataSource()
            return try {
                ds.open(
                    DataSpec.Builder()
                        .setUri(Uri.EMPTY)
                        .setKey(cacheKey)
                        .setPosition(position)
                        .setLength(toRead.toLong())
                        .build(),
                )
                var total = 0
                while (total < toRead) {
                    val n = ds.read(buffer, offset + total, toRead - total)
                    if (n <= 0) break
                    total += n
                }
                if (total == 0) -1 else total
            } catch (_: Throwable) {
                -1
            } finally {
                runCatching { ds.close() }
            }
        }

        override fun close() = Unit
    }

    private fun BeatGrid.shiftBy(offsetSec: Double): BeatGrid =
        if (abs(offsetSec) < 1e-6) {
            this
        } else {
            copy(
                firstBeatSec = firstBeatSec + offsetSec,
                beatsSec = DoubleArray(beatsSec.size) { beatsSec[it] + offsetSec },
            )
        }

    companion object {
        private const val TAG = "AudioWindowDecoder"
        private const val TARGET_SAMPLE_RATE = 11_025
        private const val HEAD_WINDOW_MS = 32_000L
        private const val TAIL_WINDOW_MS = 32_000L
        private const val MIN_ANALYZABLE_DURATION_MS = 15_000L
        private const val ANALYSIS_TIMEOUT_MS = 3_500L
        private const val MAX_MONO_SAMPLES = 45 * 22_050

        /** Finds the first 100 ms window exceeding -34 dBFS (~0.02 RMS). */
        internal fun findFirstAudibleMs(samples: FloatArray, sampleRate: Int): Long {
            val block = (sampleRate / 10).coerceAtLeast(1) // 100 ms blocks
            val blocks = samples.size / block
            for (b in 0 until blocks) {
                val rms = blockRms(samples, b * block, block)
                if (rms >= 0.02) {
                    return b * 100L
                }
            }
            return 0L
        }

        /** Finds where the trailing fade-out drops below -30 dBFS (~0.03 RMS) and stays quiet. */
        internal fun findTailQuietStartMs(samples: FloatArray, sampleRate: Int): Long? {
            val block = (sampleRate / 10).coerceAtLeast(1) // 100 ms blocks
            val blocks = samples.size / block
            if (blocks < 20) return null
            var lastLoudBlock = blocks - 1
            while (lastLoudBlock > 0 && blockRms(samples, lastLoudBlock * block, block) < 0.03) {
                lastLoudBlock--
            }
            val quietTailBlocks = (blocks - 1) - lastLoudBlock
            // Only trim if there is at least 1.5 s of quiet tail.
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
