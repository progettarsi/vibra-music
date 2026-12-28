/*
 * Vibra (2026) — unit tests for Stats for nerds formatting and plain-text report generation.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStatsFormatterTest {
    @Test
    fun `formats buffer ahead clamping negatives and percentages`() {
        assertEquals("+12.5s (65%)", PlaybackStatsFormatter.formatBufferAhead(12_500L, 65))
        assertEquals("+0.0s (0%)", PlaybackStatsFormatter.formatBufferAhead(-500L, -10))
        assertEquals("+3.0s (100%)", PlaybackStatsFormatter.formatBufferAhead(3_000L, 140))
    }

    @Test
    fun `formats decoder summary with codec bit depth sample rate channels and bitrate`() {
        val snapshot =
            PlaybackStatsSnapshot(
                mediaId = "vid123",
                sourceLabel = "Local library",
                deliveryRouteLabel = "LOCAL_URI",
                decoderCodec = "flac",
                decoderMimeType = "audio/flac",
                sampleRateHz = 96_000,
                bitDepth = 24,
                channelCount = 2,
                bitrateKbps = 2_850,
            )

        assertEquals("FLAC · 24-bit · 96 kHz · 2ch · 2850 kbps", PlaybackStatsFormatter.formatDecoderSummary(snapshot))
    }

    @Test
    fun `formats normalization gain and off state`() {
        assertEquals("Off", PlaybackStatsFormatter.formatNormalization(enabled = false, factor = 0.5f, offLabel = "Off"))
        assertEquals("1.00× (0.0 dB)", PlaybackStatsFormatter.formatNormalization(enabled = true, factor = 1.0f, offLabel = "Off"))
        assertEquals("0.50× (-6.0 dB)", PlaybackStatsFormatter.formatNormalization(enabled = true, factor = 0.5f, offLabel = "Off"))
    }

    @Test
    fun `plain text report includes local match and telemetry fields`() {
        val snapshot =
            PlaybackStatsSnapshot(
                mediaId = "vid999",
                sourceLabel = "Local library",
                deliveryRouteLabel = "LOCAL_URI",
                decoderCodec = "flac",
                sampleRateHz = 44_100,
                bitDepth = 16,
                channelCount = 2,
                bitrateKbps = 920,
                positionMs = 10_000L,
                durationMs = 200_000L,
                bufferedPositionMs = 40_000L,
                bufferedPercentage = 20,
                cachedBytes = 0L,
                cacheKey = "vid999",
                audioSessionId = 42,
                speed = 1f,
                pitch = 1f,
                normalizationEnabled = true,
                normalizationFactor = 1f,
                playbackStateLabel = "READY",
                playWhenReady = true,
                attemptStageLabel = "DIRECT",
                attemptCount = 1,
                matchedLocalTitle = "Nude (FLAC)",
                matchedLocalManual = true,
            )

        val report = PlaybackStatsFormatter.formatPlainTextReport(snapshot, cachedBytesLabel = "0 B", offLabel = "Off")
        assertTrue(report.contains("Media ID: vid999"))
        assertTrue(report.contains("Local Match (manual): Nude (FLAC)"))
        assertTrue(report.contains("Audio Session: 42"))
        assertTrue(report.contains("FLAC · 16-bit · 44.1 kHz · 2ch · 920 kbps"))
    }
}
