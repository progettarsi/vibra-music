/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import androidx.compose.runtime.Immutable

enum class CanvasCacheStatus {
    HIT_RAM,
    HIT_DISK,
    MISS_NETWORK,
    NEGATIVE_CACHE,
    DISABLED,
}

/**
 * Lightweight diagnostic snapshot for Stats for Nerds (winning provider, resolution latency,
 * cache hit/miss state, asset type, decoded resolution, and codec).
 */
@Immutable
data class CanvasDiagnosticSnapshot(
    val mediaId: String,
    val providerLabel: String,
    val assetTypeLabel: String,
    val cacheStatus: CanvasCacheStatus,
    val resolutionTimeMs: Long,
    val streamUrl: String? = null,
    val containerLabel: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoCodec: String? = null,
    val isMeteredCapped: Boolean = false,
) {
    val resolutionLabel: String
        get() = if (videoWidth > 0 && videoHeight > 0) "${videoWidth}x${videoHeight}" else "—"

    val codecSummary: String
        get() =
            listOfNotNull(
                videoCodec?.takeIf { it.isNotBlank() },
                containerLabel?.takeIf { it.isNotBlank() },
                resolutionLabel.takeIf { it != "—" },
            ).joinToString(" · ").ifBlank { "—" }

    val cacheLabel: String
        get() =
            when (cacheStatus) {
                CanvasCacheStatus.HIT_RAM -> "RAM Hit"
                CanvasCacheStatus.HIT_DISK -> "Disk Hit"
                CanvasCacheStatus.MISS_NETWORK -> "Network"
                CanvasCacheStatus.NEGATIVE_CACHE -> "Negative Cache"
                CanvasCacheStatus.DISABLED -> "Disabled"
            }
}

/** Bounded in-memory diagnostic store (no DataStore writes, zero Compose root churn). */
object CanvasDiagnosticsStore {
    private const val MAX_ENTRIES = 24
    private val lock = Any()
    private val entries =
        object : LinkedHashMap<String, CanvasDiagnosticSnapshot>(MAX_ENTRIES + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CanvasDiagnosticSnapshot>) =
                size > MAX_ENTRIES
        }

    fun recordLookup(
        mediaId: String,
        artwork: CanvasArtwork?,
        cacheStatus: CanvasCacheStatus,
        resolutionTimeMs: Long,
    ) {
        if (mediaId.isBlank()) return
        val providerLabel = artwork?.source?.displayLabel() ?: "Static"
        val assetType = artwork?.format?.displayLabel() ?: "Static"
        val url = artwork?.portraitUrl ?: artwork?.url
        val container =
            when {
                url == null -> null
                url.contains(".m3u8", ignoreCase = true) -> "HLS"
                url.contains(".mp4", ignoreCase = true) || url.contains(".m4v", ignoreCase = true) -> "MP4"
                url.contains(".webm", ignoreCase = true) -> "WebM"
                else -> "Video"
            }
        synchronized(lock) {
            val prev = entries[mediaId]
            entries[mediaId] =
                CanvasDiagnosticSnapshot(
                    mediaId = mediaId,
                    providerLabel = providerLabel,
                    assetTypeLabel = assetType,
                    cacheStatus = cacheStatus,
                    resolutionTimeMs = resolutionTimeMs.coerceAtLeast(0L),
                    streamUrl = url,
                    containerLabel = container,
                    videoWidth = if (prev?.streamUrl == url) prev?.videoWidth ?: 0 else 0,
                    videoHeight = if (prev?.streamUrl == url) prev?.videoHeight ?: 0 else 0,
                    videoCodec = if (prev?.streamUrl == url) prev?.videoCodec else null,
                    isMeteredCapped = if (prev?.streamUrl == url) prev?.isMeteredCapped ?: false else false,
                )
        }
    }

    fun recordPlaybackTelemetry(
        mediaId: String,
        streamUrl: String?,
        width: Int,
        height: Int,
        codec: String?,
        meteredCapped: Boolean,
    ) {
        if (mediaId.isBlank()) return
        synchronized(lock) {
            val existing = entries[mediaId] ?: return
            entries[mediaId] =
                existing.copy(
                    streamUrl = streamUrl ?: existing.streamUrl,
                    videoWidth = if (width > 0) width else existing.videoWidth,
                    videoHeight = if (height > 0) height else existing.videoHeight,
                    videoCodec = codec?.takeIf { it.isNotBlank() } ?: existing.videoCodec,
                    isMeteredCapped = meteredCapped,
                )
        }
    }

    fun snapshot(mediaId: String): CanvasDiagnosticSnapshot? =
        synchronized(lock) { entries[mediaId] }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }
}

fun CanvasSource.displayLabel(): String =
    when (this) {
        CanvasSource.APPLE -> "Apple Music (AMP)"
        CanvasSource.BOIDU_APPLE -> "Boidu (Apple)"
        CanvasSource.BOIDU_SPOTIFY -> "Boidu (Spotify)"
        CanvasSource.M8TEC -> "M8tec (Apple)"
        CanvasSource.TIDAL -> "Tidal"
        CanvasSource.COMMUNITY -> "Community"
        CanvasSource.EXTERNAL -> "External Module"
    }

fun CanvasFormat.displayLabel(): String =
    when (this) {
        CanvasFormat.APPLE_TALL -> "Apple Music Tall (3:4)"
        CanvasFormat.SPOTIFY_CANVAS -> "Spotify Canvas (9:16)"
        CanvasFormat.APPLE_SQUARE -> "Apple Music Square (1:1)"
        CanvasFormat.OTHER_PORTRAIT -> "Vertical Motion"
        CanvasFormat.OTHER_SQUARE -> "Motion Cover (1:1)"
    }
