/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */
package moe.rukamori.archivetune.morideobfuscator.youtubei

import okhttp3.Dns
import okhttp3.Interceptor
import java.io.IOException
import java.net.Proxy

enum class YoutubeiAudioQuality {
    LOW,
    HIGH,
    HIGHEST,
    AUTO,
}

enum class YoutubeiResolutionPriority {
    FOREGROUND,
    BACKGROUND,
}

enum class YoutubeiFailureKind {
    LOGIN_REQUIRED,
    UNAVAILABLE,
    NO_FORMAT,
    PO_TOKEN,
    NETWORK,
    HTTP,
    DECIPHER,
    TIMEOUT,
    INVALID_RESPONSE,
    INTERNAL,
}

data class YoutubeiStreamRequest(
    val mediaId: String,
    val quality: YoutubeiAudioQuality,
    val networkMetered: Boolean,
    val authFingerprint: String,
    val pinnedItag: Int? = null,
    val requiresSongMetadata: Boolean = false,
    // Vibra: also resolve a light video-only stream (a music video shown in place of the cover).
    val artworkVideo: Boolean = false,
    val allowCatalogReplacement: Boolean = true,
    val cookie: String? = null,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val accountIndex: Int? = null,
    val sessionPoToken: String? = null,
    val videoPoToken: String? = null,
    val language: String = "en",
    val location: String = "US",
    val timezone: String = "UTC",
)

data class YoutubeiResolvedStream(
    val url: String,
    val requestHeaders: Map<String, String>,
    val formatId: Int,
    val mimeType: String,
    val codecs: String,
    val bitrate: Int,
    val sampleRate: Int?,
    val contentLength: Long,
    val expiresAtMs: Long,
    val runtimeVersion: String,
    val playerId: String? = null,
    val title: String?,
    val durationSeconds: Int?,
    val thumbnailUrl: String?,
    val loudnessDb: Double?,
    val perceptualLoudnessDb: Double?,
    val playbackTrackingUrl: String?,
    val artworkVideo: YoutubeiArtworkVideo? = null,
)

/** Vibra: one resolution tier of a music video's video-only stream. */
data class YoutubeiArtworkVideoVariant(
    val url: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val bitrate: Int = 0,
    val fps: Int = 0,
    val expiresAtMs: Long,
)

/** Vibra: the video-only stream asked for with [YoutubeiStreamRequest.artworkVideo]. */
data class YoutubeiArtworkVideo(
    val url: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val expiresAtMs: Long,
    val bitrate: Int = 0,
    val fps: Int = 0,
    val variants: List<YoutubeiArtworkVideoVariant> = emptyList(),
)

data class YoutubeiNetworkConfiguration(
    val proxy: Proxy?,
    val proxyUsername: String?,
    val proxyPassword: String?,
    val dns: Dns,
    val interceptors: List<Interceptor> = emptyList(),
    val networkIdentity: String? = null,
)

class YoutubeiException(
    val kind: YoutubeiFailureKind,
    message: String,
    val httpStatus: Int? = null,
    cause: Throwable? = null,
) : IOException(message, cause)
