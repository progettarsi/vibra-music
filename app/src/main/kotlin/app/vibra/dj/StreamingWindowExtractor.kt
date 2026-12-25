/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import app.vibra.dj.analysis.TrackContextStreamAnalyzer
import app.vibra.dj.analysis.VocalPrior
import timber.log.Timber
import java.io.EOFException
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Single-pass Media3 container demuxer + [MediaCodec] PCM decoder streaming directly into
 * [TrackContextStreamAnalyzer] with bounded peak RAM (`<= 512 KB`).
 *
 * Replaces `android.media.MediaExtractor` + thrashing `CacheMediaDataSource`:
 * - Uses a single persistent read-only [CacheDataSource] (NO `FLAG_BLOCK_ON_CACHE`) wrapped in
 *   a 32 KB read-ahead buffer, or [DefaultDataSource] for local `file://`/`content://` URIs.
 * - Uses [DefaultExtractorsFactory] (`MatroskaExtractor` for WebM/Opus, `FragmentedMp4Extractor`
 *   for M4A/AAC, plus MP3/OGG/FLAC/WAV).
 * - Populates Opus `csd-0/csd-1/csd-2` and AAC `csd-0` via [MediaFormatUtil.createMediaFormatFromFormat]
 *   and explicitly requests `PCM_16BIT` (with graceful `PCM_FLOAT` fallback).
 * - Detects incomplete/truncated cache holes and marks [TrackWindowAnalysis.isCompleteWindow] = `false`
 *   so partial results are never persisted to Room DB or LRU cache.
 */
@UnstableApi
internal object StreamingWindowExtractor {
    private const val TAG = "StreamingWindowExtractor"
    private const val READ_AHEAD_BYTES = 32 * 1024
    private const val INITIAL_PACKET_CAP = 16 * 1024
    private const val MAX_PACKET_CAP = 512 * 1024
    private const val MAX_HEADER_READS = 64
    private const val MAX_EMPTY_POLLS = 40
    private const val CODEC_TIMEOUT_US = 5_000L

    fun extractAndAnalyze(
        context: Context,
        cache: Cache?,
        mediaId: String,
        uri: Uri?,
        startMs: Long,
        windowMs: Long,
        totalDurationMs: Long?,
        isTail: Boolean,
        vocalPrior: VocalPrior?,
        isCancelled: () -> Boolean,
    ): TrackWindowAnalysis? {
        val sourceSpec = resolveSource(context, cache, mediaId, uri) ?: return null
        val bufferedSource = BufferedReadOnlyDataSource(sourceSpec.dataSource, READ_AHEAD_BYTES)
        var extractor: Extractor? = null
        var decoderSession: CodecStreamSession? = null

        try {
            val baseSpec = sourceSpec.dataSpec
            val openedLength = bufferedSource.open(baseSpec)
            val totalLength =
                if (openedLength != C.LENGTH_UNSET.toLong() && openedLength > 0L) {
                    openedLength
                } else {
                    sourceSpec.knownLength
                }

            val extractors = DefaultExtractorsFactory().createExtractors()
            var input = DefaultExtractorInput(bufferedSource, 0L, totalLength)
            for (candidate in extractors) {
                if (isCancelled()) return null
                try {
                    if (candidate.sniff(input)) {
                        extractor = candidate
                        break
                    }
                } catch (_: Throwable) {
                    // Sniff failed for this container format; try next extractor.
                } finally {
                    input.resetPeekPosition()
                }
            }
            val selectedExtractor = extractor ?: return null

            val startUs = startMs.coerceAtLeast(0L) * 1_000L
            val endUs = (startMs.coerceAtLeast(0L) + windowMs) * 1_000L
            val output =
                AudioExtractorOutput(
                    startUs = startUs,
                    endUs = endUs,
                    isTail = isTail,
                    expectedWindowMs = windowMs,
                    vocalPrior = vocalPrior,
                    onCodecReady = { decoderSession = it },
                )
            selectedExtractor.init(output)

            // Phase 1: parse headers until we have both audio Format and SeekMap (or first packet).
            val positionHolder = PositionHolder()
            var headerReads = 0
            var seekPerformed = (startUs == 0L)
            var hitCacheHole = false
            var reachedEof = false

            while (!isCancelled() && !output.reachedWindowEnd) {
                // Wait for a seekable SeekMap when seeking into the tail: FragmentedMp4Extractor
                // emits a provisional Unseekable SeekMap on `moov` before parsing the `sidx` ChunkIndex.
                val seekMap = output.seekMap
                if (!seekPerformed && output.audioFormat != null && seekMap != null && seekMap.isSeekable) {
                    val seekPoint = seekMap.getSeekPoints(startUs).first
                    val seekPos = seekPoint.position.coerceAtLeast(0L)
                    selectedExtractor.seek(seekPos, seekPoint.timeUs)
                    bufferedSource.close()
                    val reopenedLen =
                        bufferedSource.open(
                            baseSpec.buildUpon().setPosition(seekPos).setLength(C.LENGTH_UNSET.toLong()).build(),
                        )
                    val effectiveLen =
                        if (reopenedLen != C.LENGTH_UNSET.toLong() && reopenedLen > 0L) {
                            seekPos + reopenedLen
                        } else {
                            totalLength
                        }
                    input = DefaultExtractorInput(bufferedSource, seekPos, effectiveLen)
                    seekPerformed = true
                    output.enableDecoding = true
                    continue
                }

                if (seekPerformed && !output.enableDecoding) {
                    output.enableDecoding = true
                }

                val result =
                    try {
                        selectedExtractor.read(input, positionHolder)
                    } catch (_: EOFException) {
                        reachedEof = true
                        Extractor.RESULT_END_OF_INPUT
                    } catch (_: IOException) {
                        // Read-only cache miss or truncated span: stop cleanly without blocking.
                        hitCacheHole = true
                        Extractor.RESULT_END_OF_INPUT
                    }

                when (result) {
                    Extractor.RESULT_CONTINUE -> {
                        if (!seekPerformed && ++headerReads >= MAX_HEADER_READS) {
                            seekPerformed = true
                            output.enableDecoding = true
                        }
                    }

                    Extractor.RESULT_SEEK -> {
                        val nextPos = positionHolder.position.coerceAtLeast(0L)
                        bufferedSource.close()
                        val reopenedLen =
                            bufferedSource.open(
                                baseSpec.buildUpon().setPosition(nextPos).setLength(C.LENGTH_UNSET.toLong()).build(),
                            )
                        val effectiveLen =
                            if (reopenedLen != C.LENGTH_UNSET.toLong() && reopenedLen > 0L) {
                                nextPos + reopenedLen
                            } else {
                                totalLength
                            }
                        input = DefaultExtractorInput(bufferedSource, nextPos, effectiveLen)
                    }

                    Extractor.RESULT_END_OF_INPUT -> break
                }
            }

            if (isCancelled()) return null

            val session = decoderSession ?: return null
            session.drainEndOfStream()

            val decodedMs = session.decodedDurationMs
            val expectedDurationMs =
                if (totalDurationMs != null && totalDurationMs > startMs) {
                    min(windowMs, totalDurationMs - startMs)
                } else {
                    windowMs
                }
            val complete =
                !hitCacheHole && (
                    output.reachedWindowEnd ||
                        (reachedEof && decodedMs >= expectedDurationMs * 0.75) ||
                        decodedMs >= expectedDurationMs * 0.80
                    )

            return session.finish(isCompleteWindow = complete)
        } catch (t: Throwable) {
            Timber.tag(TAG).d(t, "Streaming window extraction skipped for mediaId=%s", mediaId)
            return null
        } finally {
            runCatching { decoderSession?.release() }
            runCatching { extractor?.release() }
            runCatching { bufferedSource.close() }
        }
    }

    private data class ResolvedSource(
        val dataSource: DataSource,
        val dataSpec: DataSpec,
        val knownLength: Long,
    )

    private fun resolveSource(
        context: Context,
        cache: Cache?,
        mediaId: String,
        uri: Uri?,
    ): ResolvedSource? {
        if (uri != null && (uri.scheme == "file" || uri.scheme == "content")) {
            return ResolvedSource(
                dataSource = DefaultDataSource.Factory(context).createDataSource(),
                dataSpec = DataSpec.Builder().setUri(uri).build(),
                knownLength = C.LENGTH_UNSET.toLong(),
            )
        }
        val backingCache = cache ?: return null
        val contentLength =
            runCatching {
                val metaLen = ContentMetadata.getContentLength(backingCache.getContentMetadata(mediaId))
                if (metaLen != C.LENGTH_UNSET.toLong() && metaLen > 0L) {
                    metaLen
                } else {
                    backingCache.getCachedSpans(mediaId).maxOfOrNull { it.position + it.length } ?: 0L
                }
            }.getOrDefault(0L)
        if (contentLength <= 0L) return null

        // Strictly read-only CacheDataSource: NO FLAG_BLOCK_ON_CACHE, NO upstream network, NO cache writes.
        val cacheDs =
            CacheDataSource.Factory()
                .setCache(backingCache)
                .setUpstreamDataSourceFactory(null)
                .setCacheWriteDataSinkFactory(null)
                .setFlags(0)
                .createDataSource()

        val spec =
            DataSpec.Builder()
                .setUri(Uri.EMPTY)
                .setKey(mediaId)
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .build()
        return ResolvedSource(cacheDs, spec, contentLength)
    }

    /**
     * Lightweight 32 KB read-ahead wrapper around a read-only [DataSource] so container parsing
     * never incurs thousands of tiny `read()` calls on disk or cache spans.
     */
    private class BufferedReadOnlyDataSource(
        private val upstream: DataSource,
        bufferSize: Int,
    ) : DataSource {
        private val buffer = ByteArray(bufferSize)
        private var bufPos = 0
        private var bufLimit = 0
        private var opened = false

        override fun addTransferListener(transferListener: TransferListener) {
            upstream.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            bufPos = 0
            bufLimit = 0
            val len = upstream.open(dataSpec)
            opened = true
            return len
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (bufPos >= bufLimit) {
                bufPos = 0
                val n = upstream.read(buffer, 0, buffer.size)
                if (n == C.RESULT_END_OF_INPUT) {
                    bufLimit = 0
                    return C.RESULT_END_OF_INPUT
                }
                bufLimit = n
            }
            val available = bufLimit - bufPos
            val toCopy = min(length, available)
            System.arraycopy(buffer, bufPos, target, offset, toCopy)
            bufPos += toCopy
            return toCopy
        }

        override fun getUri(): Uri? = upstream.uri

        override fun close() {
            bufPos = 0
            bufLimit = 0
            if (opened) {
                opened = false
                upstream.close()
            }
        }
    }

    private class AudioExtractorOutput(
        private val startUs: Long,
        private val endUs: Long,
        private val isTail: Boolean,
        private val expectedWindowMs: Long,
        private val vocalPrior: VocalPrior?,
        private val onCodecReady: (CodecStreamSession) -> Unit,
    ) : ExtractorOutput {
        var audioFormat: Format? = null
        var seekMap: SeekMap? = null
        var enableDecoding: Boolean = false
        var reachedWindowEnd: Boolean = false

        private var audioTrackId: Int = C.INDEX_UNSET
        private var audioTrackOutput: AudioSampleTrackOutput? = null
        private val discardOutput = DiscardTrackOutput()

        override fun track(id: Int, type: Int): TrackOutput {
            if (type == C.TRACK_TYPE_AUDIO && audioTrackId == C.INDEX_UNSET) {
                audioTrackId = id
                val out =
                    AudioSampleTrackOutput(
                        startUs = startUs,
                        endUs = endUs,
                        isTail = isTail,
                        expectedWindowMs = expectedWindowMs,
                        vocalPrior = vocalPrior,
                        onFormat = { fmt -> audioFormat = fmt },
                        onCodecReady = onCodecReady,
                        isDecodingEnabled = { enableDecoding },
                        onWindowEnd = { reachedWindowEnd = true },
                    )
                audioTrackOutput = out
                return out
            }
            return discardOutput
        }

        override fun endTracks() = Unit

        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }

    private class DiscardTrackOutput : TrackOutput {
        private val scratch = ByteArray(4096)

        override fun format(format: Format) = Unit

        override fun sampleData(
            input: DataReader,
            length: Int,
            allowEndOfInput: Boolean,
            sampleDataPart: Int,
        ): Int {
            val n = input.read(scratch, 0, min(length, scratch.size))
            if (n == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT
                throw EOFException()
            }
            return n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
        }

        override fun sampleMetadata(
            timeUs: Long,
            flags: Int,
            size: Int,
            offset: Int,
            cryptoData: TrackOutput.CryptoData?,
        ) = Unit
    }

    private class AudioSampleTrackOutput(
        private val startUs: Long,
        private val endUs: Long,
        private val isTail: Boolean,
        private val expectedWindowMs: Long,
        private val vocalPrior: VocalPrior?,
        private val onFormat: (Format) -> Unit,
        private val onCodecReady: (CodecStreamSession) -> Unit,
        private val isDecodingEnabled: () -> Boolean,
        private val onWindowEnd: () -> Unit,
    ) : TrackOutput {
        private var format: Format? = null
        private var session: CodecStreamSession? = null
        private var sampleBuf = ByteArray(INITIAL_PACKET_CAP)
        private var sampleLen = 0

        override fun format(format: Format) {
            if (MimeTypes.isAudio(format.sampleMimeType)) {
                this.format = format
                onFormat(format)
            }
        }

        override fun sampleData(
            input: DataReader,
            length: Int,
            allowEndOfInput: Boolean,
            sampleDataPart: Int,
        ): Int {
            ensureCapacity(sampleLen + length)
            val n = input.read(sampleBuf, sampleLen, length)
            if (n == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT
                throw EOFException()
            }
            sampleLen += n
            return n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            ensureCapacity(sampleLen + length)
            data.readBytes(sampleBuf, sampleLen, length)
            sampleLen += length
        }

        override fun sampleMetadata(
            timeUs: Long,
            flags: Int,
            size: Int,
            offset: Int,
            cryptoData: TrackOutput.CryptoData?,
        ) {
            val packetEnd = (sampleLen - offset).coerceIn(0, sampleLen)
            val packetStart = (packetEnd - size).coerceAtLeast(0)
            val packetSize = (packetEnd - packetStart).coerceAtLeast(0)

            try {
                if (!isDecodingEnabled() || packetSize <= 0) return
                val fmt = format ?: return
                if (timeUs > endUs) {
                    onWindowEnd()
                    return
                }

                val activeSession =
                    session ?: CodecStreamSession.create(
                        format = fmt,
                        startUs = startUs,
                        endUs = endUs,
                        isTail = isTail,
                        expectedWindowMs = expectedWindowMs,
                        vocalPrior = vocalPrior,
                    )?.also {
                        session = it
                        onCodecReady(it)
                    } ?: return

                if (activeSession.queuePacket(sampleBuf, packetStart, packetSize, timeUs)) {
                    onWindowEnd()
                }
            } finally {
                consumePacket(packetEnd)
            }
        }

        /**
         * Preserves trailing `offset` bytes already loaded into [sampleBuf] for the next packet
         * (Media3 contract used by WebM/Opus lacing, MP3, and Ogg extractors).
         */
        private fun consumePacket(packetEnd: Int) {
            val trailing = (sampleLen - packetEnd).coerceAtLeast(0)
            if (trailing > 0 && packetEnd > 0) {
                System.arraycopy(sampleBuf, packetEnd, sampleBuf, 0, trailing)
            }
            sampleLen = trailing
        }

        private fun ensureCapacity(required: Int) {
            if (required <= sampleBuf.size) return
            val nextCap = min(MAX_PACKET_CAP, max(required, sampleBuf.size * 2))
            if (required > nextCap) {
                sampleLen = 0
                return
            }
            sampleBuf = sampleBuf.copyOf(nextCap)
        }
    }

    private class CodecStreamSession private constructor(
        private val codec: MediaCodec,
        private var sampleRate: Int,
        private var channels: Int,
        private var isFloatPcm: Boolean,
        private val startUs: Long,
        private val endUs: Long,
        private val isTail: Boolean,
        private val expectedWindowMs: Long,
        private val vocalPrior: VocalPrior?,
    ) {
        private var analyzer: TrackContextStreamAnalyzer? = null
        private val info = MediaCodec.BufferInfo()
        private var eosQueued = false

        val decodedDurationMs: Long
            get() = analyzer?.decodedDurationMs ?: 0L

        /**
         * Queues one demuxed compressed packet and drains available PCM frames directly into
         * [TrackContextStreamAnalyzer]. Returns `true` when [endUs] is reached.
         */
        fun queuePacket(data: ByteArray, offset: Int, size: Int, ptsUs: Long): Boolean {
            var queued = false
            var attempts = 0
            while (!queued && attempts < MAX_EMPTY_POLLS) {
                val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf != null && inBuf.capacity() >= size) {
                        inBuf.clear()
                        inBuf.put(data, offset, size)
                        codec.queueInputBuffer(inIdx, 0, size, ptsUs, 0)
                    } else {
                        codec.queueInputBuffer(inIdx, 0, 0, ptsUs, 0)
                    }
                    queued = true
                }
                if (drainOutputs(drainAll = false)) return true
                attempts++
            }
            return drainOutputs(drainAll = false)
        }

        fun drainEndOfStream() {
            if (!eosQueued) {
                eosQueued = true
                for (attempt in 0 until 20) {
                    val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        break
                    }
                    if (drainOutputs(drainAll = false)) return
                }
            }
            drainOutputs(drainAll = true)
        }

        fun finish(isCompleteWindow: Boolean): TrackWindowAnalysis? =
            analyzer?.finish(isCompleteWindow = isCompleteWindow)

        fun release() {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }

        private fun drainOutputs(drainAll: Boolean): Boolean {
            var emptyPolls = 0
            while (emptyPolls < if (drainAll) MAX_EMPTY_POLLS else 2) {
                val outIdx = codec.dequeueOutputBuffer(info, if (drainAll) CODEC_TIMEOUT_US else 0L)
                when {
                    outIdx >= 0 -> {
                        emptyPolls = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        val ptsUs = info.presentationTimeUs
                        if (outBuf != null && info.size > 0 && ptsUs + 100_000L >= startUs) {
                            val activeAnalyzer =
                                analyzer ?: TrackContextStreamAnalyzer(
                                    srcSampleRate = sampleRate,
                                    windowStartMs = (ptsUs.coerceAtLeast(0L)) / 1_000L,
                                    isTail = isTail,
                                    vocalPrior = vocalPrior,
                                    expectedWindowMs = expectedWindowMs,
                                ).also { analyzer = it }

                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val ch = channels.coerceAtLeast(1)
                            if (isFloatPcm) {
                                val floats = outBuf.asFloatBuffer()
                                val frames = floats.remaining() / ch
                                for (f in 0 until frames) {
                                    val l = floats.get()
                                    val r = if (ch >= 2) floats.get() else l
                                    for (extra in 2 until ch) floats.get()
                                    activeAnalyzer.processFullRateSample(l, r)
                                }
                            } else {
                                val shorts = outBuf.asShortBuffer()
                                val frames = shorts.remaining() / ch
                                for (f in 0 until frames) {
                                    val l = shorts.get() / 32768f
                                    val r = if (ch >= 2) shorts.get() / 32768f else l
                                    for (extra in 2 until ch) shorts.get()
                                    activeAnalyzer.processFullRateSample(l, r)
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || ptsUs >= endUs) {
                            return true
                        }
                    }

                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        emptyPolls = 0
                        val fmt = codec.outputFormat
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            isFloatPcm = fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                    }

                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!drainAll) return false
                        emptyPolls++
                    }

                    else -> emptyPolls++
                }
            }
            return false
        }

        companion object {
            fun create(
                format: Format,
                startUs: Long,
                endUs: Long,
                isTail: Boolean,
                expectedWindowMs: Long,
                vocalPrior: VocalPrior?,
            ): CodecStreamSession? {
                val mime = format.sampleMimeType ?: return null
                val mediaFormat = MediaFormatUtil.createMediaFormatFromFormat(format)
                mediaFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

                val codec =
                    createConfiguredCodec(
                        create = { MediaCodec.createDecoderByType(mime) },
                        configure = { it.configure(mediaFormat, null, null, 0) },
                        start = { it.start() },
                        release = { it.release() },
                        onFailure = { t ->
                            Timber.tag(TAG).d(t, "MediaCodec init failed for mime=%s", mime)
                        },
                    ) ?: return null

                val sr = format.sampleRate.takeIf { it > 0 } ?: 48_000
                val ch = format.channelCount.takeIf { it > 0 } ?: 2
                return CodecStreamSession(
                    codec = codec,
                    sampleRate = sr,
                    channels = ch,
                    isFloatPcm = false,
                    startUs = startUs,
                    endUs = endUs,
                    isTail = isTail,
                    expectedWindowMs = expectedWindowMs,
                    vocalPrior = vocalPrior,
                )
            }
        }
    }

    internal inline fun <T> createConfiguredCodec(
        create: () -> T,
        configure: (T) -> Unit,
        start: (T) -> Unit,
        release: (T) -> Unit,
        onFailure: (Throwable) -> Unit = {},
    ): T? {
        var created: T? = null
        return try {
            create().also { codec ->
                created = codec
                configure(codec)
                start(codec)
            }
        } catch (t: Throwable) {
            created?.let { codec -> runCatching { release(codec) } }
            onFailure(t)
            null
        }
    }
}
