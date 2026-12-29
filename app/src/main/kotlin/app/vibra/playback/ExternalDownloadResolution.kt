/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalSourceRouter
import java.io.IOException
import kotlinx.coroutines.CancellationException
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.playback.stream.ResolvedAudioStream
import moe.rukamori.archivetune.playback.stream.StreamSource

internal fun shouldTryExternalDownload(
    hasActiveAudioSources: Boolean,
    plan: DownloadRecoveryPlan?,
): Boolean = hasActiveAudioSources && (plan == null || plan.shouldTryExternal)

internal fun canReusePlaybackCacheForDownload(
    hasActiveAudioSources: Boolean,
    isOnline: Boolean,
    plan: DownloadRecoveryPlan?,
): Boolean {
    val externalPending = hasActiveAudioSources && isOnline && (plan?.shouldTryExternal ?: true)
    if (externalPending) return false
    return plan == null || (!plan.exhausted && plan.stage == PlaybackStage.DIRECT)
}

internal fun ExternalAudioStream.toResolvedDownloadStream(
    title: String? = null,
    durationSeconds: Int? = null,
    thumbnailUrl: String? = null,
): ResolvedAudioStream {
    val resolvedMimeType = inferExternalDownloadMimeType(codec, url, qualityLabel)
    val resolvedCodec = inferExternalDownloadCodec(codec, resolvedMimeType, qualityLabel)
    return ResolvedAudioStream(
        url = url,
        requestHeaders = headers,
        formatId = -1,
        mimeType = resolvedMimeType,
        codecs = resolvedCodec,
        bitrate = bitrateKbps?.takeIf { it > 0 }?.times(1_000) ?: 0,
        sampleRate = sampleRateHz?.takeIf { it > 0 },
        contentLength = -1L,
        expiresAtMs = Long.MAX_VALUE,
        authFingerprint = "external:$sourceId:$qualityLabel",
        source = StreamSource.EXTERNAL,
        title = title,
        durationSeconds = durationSeconds,
        thumbnailUrl = thumbnailUrl,
    )
}

internal fun resolveDownloadFormatEntity(
    mediaId: String,
    resolved: ResolvedAudioStream,
    existingFormat: FormatEntity?,
    observedContentLength: Long = 0L,
): FormatEntity {
    val fallbackFormat = if (resolved.source == StreamSource.EXTERNAL) null else existingFormat
    val effectiveContentLength =
        resolved.contentLength.takeIf { it > 0L }
            ?: observedContentLength.takeIf { it > 0L }
            ?: fallbackFormat?.contentLength
            ?: 0L
    return FormatEntity(
        id = mediaId,
        itag = resolved.formatId.takeIf { it > 0 } ?: fallbackFormat?.itag ?: -1,
        mimeType = resolved.mimeType.ifBlank { fallbackFormat?.mimeType.orEmpty() },
        codecs = resolved.codecs.ifBlank { fallbackFormat?.codecs.orEmpty() },
        bitrate = resolved.bitrate.takeIf { it > 0 } ?: fallbackFormat?.bitrate ?: 0,
        sampleRate = resolved.sampleRate ?: fallbackFormat?.sampleRate,
        contentLength = effectiveContentLength,
        loudnessDb = resolved.loudnessDb ?: existingFormat?.loudnessDb,
        perceptualLoudnessDb = resolved.perceptualLoudnessDb ?: existingFormat?.perceptualLoudnessDb,
        playbackUrl = resolved.playbackTrackingUrl ?: fallbackFormat?.playbackUrl,
    )
}

internal fun resolveDownloadStreamWithPlan(
    plan: DownloadRecoveryPlan?,
    hasActiveExternalSources: Boolean,
    allowYouTubeFallback: Boolean,
    routeExternal: (skipIds: Set<String>) -> ExternalSourceRouter.Route?,
    mapExternalStream: (ExternalAudioStream) -> ResolvedAudioStream,
    resolveYouTubeDirect: () -> ResolvedAudioStream,
    resolveYouTubeFallback: (PlaybackStage) -> ResolvedAudioStream,
): ResolvedAudioStream {
    if (plan?.exhausted == true) {
        throw IOException("Download sources exhausted")
    }

    if (shouldTryExternalDownload(hasActiveExternalSources, plan)) {
        val route =
            try {
                routeExternal(plan?.failedExternalIds().orEmpty())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (interrupted: InterruptedException) {
                throw interrupted
            } catch (_: Exception) {
                null
            }
        when (route) {
            is ExternalSourceRouter.Route.External -> {
                plan?.markExternalActive(route.stream.sourceId)
                return mapExternalStream(route.stream)
            }
            ExternalSourceRouter.Route.Exhausted -> {
                plan?.exhaust()
                throw IOException("No external or YouTube download source available")
            }
            ExternalSourceRouter.Route.YouTube, null -> {
                plan?.markExternalUnavailable()
            }
        }
    }

    if (plan?.exhausted == true || !allowYouTubeFallback) {
        plan?.exhaust()
        throw IOException("Download sources exhausted")
    }

    return if (plan == null || plan.stage == PlaybackStage.DIRECT) {
        resolveYouTubeDirect()
    } else {
        resolveYouTubeFallback(plan.stage)
    }
}

private fun inferExternalDownloadMimeType(
    codec: String?,
    url: String,
    qualityLabel: String,
): String {
    when (codec?.trim()?.uppercase()) {
        "FLAC" -> return "audio/flac"
        "ALAC" -> return "audio/alac"
        "AAC", "MP4A", "M4A" -> return "audio/mp4a-latm"
        "DOLBY ATMOS", "EAC3-JOC", "EC+3" -> return "audio/eac3-joc"
        "MP3" -> return "audio/mpeg"
        "OPUS" -> return "audio/opus"
        "E-AC-3", "EAC3" -> return "audio/eac3"
        "AC-3", "AC3" -> return "audio/ac3"
        "WAV", "PCM" -> return "audio/wav"
        "OGG", "VORBIS" -> return "audio/ogg"
    }
    val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
    when {
        cleanPath.endsWith(".flac") -> return "audio/flac"
        cleanPath.endsWith(".alac") -> return "audio/alac"
        cleanPath.endsWith(".m4a") || cleanPath.endsWith(".mp4") -> return "audio/mp4"
        cleanPath.endsWith(".aac") -> return "audio/mp4a-latm"
        cleanPath.endsWith(".mp3") -> return "audio/mpeg"
        cleanPath.endsWith(".opus") || cleanPath.endsWith(".webm") -> return "audio/webm"
        cleanPath.endsWith(".ogg") -> return "audio/ogg"
        cleanPath.endsWith(".wav") -> return "audio/wav"
    }
    val labelUpper = qualityLabel.trim().uppercase()
    return when {
        labelUpper.contains("FLAC") -> "audio/flac"
        labelUpper.contains("ALAC") -> "audio/alac"
        labelUpper.contains("ATMOS") -> "audio/eac3-joc"
        else -> ""
    }
}

private fun inferExternalDownloadCodec(
    codec: String?,
    mimeType: String,
    qualityLabel: String,
): String {
    codec?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return when (mimeType.substringBefore(';').trim().lowercase()) {
        "audio/flac" -> "FLAC"
        "audio/alac" -> "ALAC"
        "audio/mp4a-latm", "audio/aac", "audio/mp4" -> "AAC"
        "audio/eac3-joc" -> "DOLBY ATMOS"
        "audio/mpeg" -> "MP3"
        "audio/opus", "audio/webm" -> "Opus"
        "audio/eac3" -> "E-AC-3"
        "audio/ac3" -> "AC-3"
        "audio/wav" -> "WAV"
        "audio/ogg" -> "Vorbis"
        else -> qualityLabel.trim()
    }
}
