/*
 * Vibra (2026) — live runtime playback telemetry snapshot for the Stats for nerds card
 * inside Details (ShowMediaInfo).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

/** Immutable runtime snapshot captured only while the Details sheet is open for the active track. */
@Immutable
data class PlaybackStatsSnapshot(
    val mediaId: String,
    val sourceLabel: String,
    val deliveryRouteLabel: String,
    val decoderCodec: String? = null,
    val decoderMimeType: String? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channelCount: Int? = null,
    val bitrateKbps: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val bufferedPercentage: Int = 0,
    val cachedBytes: Long = 0L,
    val cacheKey: String = mediaId,
    val audioSessionId: Int = 0,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val normalizationEnabled: Boolean = false,
    val normalizationFactor: Float = 1f,
    val playbackStateLabel: String = "IDLE",
    val playWhenReady: Boolean = false,
    val attemptStageLabel: String = "DIRECT",
    val attemptCount: Int = 0,
    val lastErrorSummary: String? = null,
    val matchedLocalTitle: String? = null,
    val matchedLocalManual: Boolean? = null,
) {
    val bufferAheadMs: Long
        get() = (bufferedPositionMs - positionMs).coerceAtLeast(0L)
}

object PlaybackStatsFormatter {
    fun formatBufferAhead(
        bufferAheadMs: Long,
        bufferedPercentage: Int,
    ): String {
        val clampedMs = bufferAheadMs.coerceAtLeast(0L)
        val seconds = clampedMs / 1000.0
        val pct = bufferedPercentage.coerceIn(0, 100)
        return String.format(Locale.US, "+%.1fs (%d%%)", seconds, pct)
    }

    fun formatDecoderSummary(snapshot: PlaybackStatsSnapshot): String? {
        val parts =
            buildList {
                val codecText =
                    snapshot.decoderCodec?.takeIf { it.isNotBlank() }
                        ?: snapshot.decoderMimeType?.substringAfter('/')?.takeIf { it.isNotBlank() }
                codecText?.let { add(it.uppercase(Locale.US)) }
                snapshot.bitDepth?.takeIf { it > 0 }?.let { add("${it}-bit") }
                snapshot.sampleRateHz?.takeIf { it > 0 }?.let { hz ->
                    if (hz % 1_000 == 0) add("${hz / 1_000} kHz")
                    else add(String.format(Locale.US, "%.1f kHz", hz / 1000.0))
                }
                snapshot.channelCount?.takeIf { it > 0 }?.let { ch -> add("${ch}ch") }
                snapshot.bitrateKbps?.takeIf { it > 0 }?.let { add("$it kbps") }
            }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun formatSpeedPitch(
        speed: Float,
        pitch: Float,
    ): String = String.format(Locale.US, "%.2f× / %.2f×", speed, pitch)

    fun formatNormalization(
        enabled: Boolean,
        factor: Float,
        offLabel: String,
    ): String {
        if (!enabled) return offLabel
        val safeFactor = factor.coerceAtLeast(0.0001f)
        val db = (20.0 * ln(safeFactor.toDouble()) / ln(10.0))
        val formattedDb =
            if (abs(db) < 0.05) {
                "0.0 dB"
            } else {
                String.format(Locale.US, "%+.1f dB", db)
            }
        return String.format(Locale.US, "%.2f× (%s)", safeFactor, formattedDb)
    }

    fun formatPlainTextReport(
        snapshot: PlaybackStatsSnapshot,
        cachedBytesLabel: String,
        offLabel: String,
    ): String =
        buildString {
            appendLine("Media ID: ${snapshot.mediaId}")
            appendLine("Source: ${snapshot.sourceLabel}")
            appendLine("Route: ${snapshot.deliveryRouteLabel}")
            formatDecoderSummary(snapshot)?.let { appendLine("Decoder: $it") }
            snapshot.decoderMimeType?.takeIf { it.isNotBlank() }?.let { appendLine("MIME: $it") }
            appendLine("State: ${snapshot.playbackStateLabel} (playWhenReady=${snapshot.playWhenReady})")
            appendLine("Buffer: ${formatBufferAhead(snapshot.bufferAheadMs, snapshot.bufferedPercentage)}")
            appendLine("Cache: $cachedBytesLabel (key=${snapshot.cacheKey})")
            appendLine("Audio Session: ${snapshot.audioSessionId}")
            appendLine("Speed / Pitch: ${formatSpeedPitch(snapshot.speed, snapshot.pitch)}")
            appendLine("Normalization: ${formatNormalization(snapshot.normalizationEnabled, snapshot.normalizationFactor, offLabel)}")
            appendLine("Attempt: ${snapshot.attemptStageLabel} (#${snapshot.attemptCount})")
            snapshot.matchedLocalTitle?.let { localTitle ->
                val mode = if (snapshot.matchedLocalManual == true) "manual" else "auto"
                appendLine("Local Match ($mode): $localTitle")
            }
            snapshot.lastErrorSummary?.takeIf { it.isNotBlank() }?.let { appendLine("Last Error: $it") }
        }.trimEnd()
}
