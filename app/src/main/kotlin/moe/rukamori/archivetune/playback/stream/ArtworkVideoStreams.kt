/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.playback.stream

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** One resolution tier of a music video's video-only stream. */
@Immutable
data class ArtworkVideoVariant(
    val url: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val bitrate: Int = 0,
    val fps: Int = 0,
) {
    /** Width / height of the picture (16:9 when the stream did not say). */
    val aspectRatio: Float
        get() = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f

    /** Conservative bitrate estimate (bps) used when a format does not report bitrate explicitly. */
    val estimatedBitrateBps: Long
        get() =
            if (bitrate > 0) {
                bitrate.toLong()
            } else {
                when {
                    height <= 260 -> 260_000L
                    height <= 380 -> 550_000L
                    height <= 520 -> 1_100_000L
                    else -> 2_200_000L
                }
            }
}

/**
 * A music video's light, video-only stream, resolved together with its audio. The player
 * shows it in place of the cover, muted and following the audio. [variants] lists ascending
 * resolution tiers so playback can fast-start at low resolution and upgrade safely when smooth.
 */
@Immutable
data class ArtworkVideoStream(
    val mediaId: String,
    val url: String,
    val requestHeaders: Map<String, String>,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val expiresAtMs: Long,
    val variants: List<ArtworkVideoVariant> = emptyList(),
) {
    /** Width / height of the picture (16:9 when the stream did not say). */
    val aspectRatio: Float
        get() = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f

    /** Resolution ladder ordered from lightest (fast-start) to sharpest. */
    val orderedVariants: List<ArtworkVideoVariant>
        get() =
            if (variants.isNotEmpty()) {
                variants.sortedWith(compareBy<ArtworkVideoVariant>({ it.height }, { it.estimatedBitrateBps }))
            } else {
                listOf(
                    ArtworkVideoVariant(
                        url = url,
                        mimeType = mimeType,
                        width = width,
                        height = height,
                    ),
                )
            }
}

/**
 * Vibra: the artwork videos the stream resolver found, by media id. Written by the service's
 * resolutions (current and preloaded tracks), read by the player. Only the last few are kept;
 * a stream that failed to play is not offered again.
 */
object ArtworkVideoStreams {
    private val streams = MutableStateFlow<Map<String, ArtworkVideoStream>>(emptyMap())
    private val failed = MutableStateFlow<Set<String>>(emptySet())

    fun publish(stream: ArtworkVideoStream) {
        if (stream.mediaId in failed.value) return
        streams.update { current ->
            (current - stream.mediaId + (stream.mediaId to stream)).entries
                .toList()
                .takeLast(MaxStreams)
                .associate { it.key to it.value }
        }
    }

    /** The still valid stream of [mediaId], or null. */
    fun stream(mediaId: String): Flow<ArtworkVideoStream?> =
        streams
            .map { it[mediaId]?.takeIf { stream -> stream.expiresAtMs > System.currentTimeMillis() + ExpirySafetyMillis } }
            .distinctUntilChanged()

    /** [mediaId]'s video could not be played: the cover stays for good (this session). */
    fun markFailed(mediaId: String) {
        failed.update { it + mediaId }
        streams.update { it - mediaId }
    }

    private const val MaxStreams = 12
    private const val ExpirySafetyMillis = 60_000L
}
