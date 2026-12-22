/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.mediainfo

import app.vibra.algo.db.AlgoSongFeature
import app.vibra.algo.db.AlgoSongTag
import app.vibra.algo.features.FeatureSource
import app.vibra.dj.db.DjTrackProfileEntity
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackDetailsEnrichmentTest {
    @Test
    fun resolvesSourceAcrossLocalSpotifyAndYouTubeVariants() {
        val local = TrackDetailsMapper.resolveSource(
            isLocal = true,
            hasSpotifyLink = true,
            spotifyTrackId = "sp123",
            isMusicVideo = true,
        )
        assertEquals(TrackSourceKind.LOCAL, local.kind)
        assertFalse(local.isMusicVideo)
        assertNull(local.spotifyTrackId)

        val spotify = TrackDetailsMapper.resolveSource(
            isLocal = false,
            hasSpotifyLink = true,
            spotifyTrackId = "4cOdK2wGLETKBW3PvgPWqT",
            externalAudioSource = "Hi-Res Module",
        )
        assertEquals(TrackSourceKind.SPOTIFY, spotify.kind)
        assertEquals("4cOdK2wGLETKBW3PvgPWqT", spotify.spotifyTrackId)
        assertEquals("Hi-Res Module", spotify.externalAudioSource)

        val youtubeVideo = TrackDetailsMapper.resolveSource(
            isLocal = false,
            hasSpotifyLink = false,
            spotifyTrackId = null,
            isMusicVideo = true,
        )
        assertEquals(TrackSourceKind.YOUTUBE, youtubeVideo.kind)
        assertTrue(youtubeVideo.isMusicVideo)
        assertFalse(youtubeVideo.isPodcast)
        assertNull(youtubeVideo.spotifyTrackId)
    }

    @Test
    fun resolvesAudioAnalysisWithLocalPriorityCamelotKeyAndTags() {
        val djProfile = sampleDjProfile(
            bpm = 122.0,
            camelotKey = 7, // Am · 8A
            keyConfidence = 0.62f,
        )
        val localFeature = AlgoSongFeature(
            songId = "song-1",
            energy = 0.84,
            bpm = 128.4,
            loudness = -6.2,
            mbid = null,
            sources = FeatureSource.LOCAL_AUDIO,
            status = 1,
            fetchedAt = 1_000L,
        )
        val tags = listOf(
            AlgoSongTag("song-1", "edm", 0.9, FeatureSource.MUSICBRAINZ),
            AlgoSongTag("song-1", "feelgood", 0.7, FeatureSource.YOUTUBE),
            AlgoSongTag("song-1", "hip-hop", 0.5, FeatureSource.MUSICBRAINZ),
            AlgoSongTag("song-1", "lo-fi", 0.3, FeatureSource.LYRICS),
            AlgoSongTag("song-1", "   ", 0.9, FeatureSource.MUSICBRAINZ),
        )

        val analysis = TrackDetailsMapper.resolveAudioAnalysis(
            feature = localFeature,
            djProfile = djProfile,
            tags = tags,
            formatLoudnessDb = -7.0,
        )

        assertNotNull(analysis)
        assertEquals(128, analysis!!.bpm)
        assertEquals(84, analysis.energyPercent)
        assertEquals(TrackEnergyLevel.HIGH, analysis.energyLevel)
        assertEquals("Am", analysis.musicalKey)
        assertEquals("8A", analysis.camelotCode)
        assertEquals("Am · 8A", analysis.keyDisplay)
        assertEquals(listOf("EDM", "Feel-good", "Hip-Hop", "Lo-Fi"), analysis.tags)
    }

    @Test
    fun fallsBackToDjProfileAndReturnsNullWhenAnalysisUnavailable() {
        val djOnly = TrackDetailsMapper.resolveAudioAnalysis(
            feature = null,
            djProfile = sampleDjProfile(
                bpm = 96.2,
                camelotKey = 19, // C · 8B
                keyConfidence = 0.45f,
            ),
            tags = emptyList(),
            formatLoudnessDb = null,
        )
        assertNotNull(djOnly)
        assertEquals(96, djOnly!!.bpm)
        assertEquals("C · 8B", djOnly.keyDisplay)
        assertNotNull(djOnly.energyPercent)

        val lowConfidenceKey = TrackDetailsMapper.resolveAudioAnalysis(
            feature = null,
            djProfile = sampleDjProfile(
                bpm = null,
                camelotKey = 7,
                keyConfidence = 0.05f,
                percCurve = ByteArray(0),
                energyCurve = ByteArray(0),
                headLufs = null,
                tailLufs = null,
            ),
            tags = emptyList(),
            formatLoudnessDb = null,
        )
        assertNull(lowConfidenceKey)

        val empty = TrackDetailsMapper.resolveAudioAnalysis(
            feature = null,
            djProfile = null,
            tags = emptyList(),
            formatLoudnessDb = -5.0, // loudness alone is too weak to estimate energy
        )
        assertNull(empty)
    }

    @Test
    fun formatsCamelotKeysAndEnergyLevelsAccurately() {
        assertEquals("1A", TrackDetailsMapper.formatCamelotCode(0))
        assertEquals("A♭m", TrackDetailsMapper.formatMusicalKey(0))
        assertEquals("12A", TrackDetailsMapper.formatCamelotCode(11))
        assertEquals("C♯m", TrackDetailsMapper.formatMusicalKey(11))
        assertEquals("1B", TrackDetailsMapper.formatCamelotCode(12))
        assertEquals("B", TrackDetailsMapper.formatMusicalKey(12))
        assertEquals("12B", TrackDetailsMapper.formatCamelotCode(23))
        assertEquals("E", TrackDetailsMapper.formatMusicalKey(23))
        assertNull(TrackDetailsMapper.formatCamelotCode(-1))
        assertNull(TrackDetailsMapper.formatCamelotCode(24))

        assertEquals(TrackEnergyLevel.LOW, TrackDetailsMapper.classifyEnergy(25))
        assertEquals(TrackEnergyLevel.MEDIUM, TrackDetailsMapper.classifyEnergy(55))
        assertEquals(TrackEnergyLevel.HIGH, TrackDetailsMapper.classifyEnergy(85))
    }

    @Test
    fun resolvesPersonalStatsAndFormatsDurationAndLastPlayed() {
        assertNull(TrackDetailsMapper.resolvePersonalStats(null, songTotalPlayTimeMs = 0L))
        assertNull(
            TrackDetailsMapper.resolvePersonalStats(
                SongListeningStatsRow(eventCount = 0, eventPlayTimeMs = 0L, lastPlayedEpochMillis = null, lifetimePlayCount = 0),
                songTotalPlayTimeMs = 0L,
            ),
        )

        val stats = TrackDetailsMapper.resolvePersonalStats(
            row = SongListeningStatsRow(
                eventCount = 12,
                eventPlayTimeMs = 2_400_000L,
                lastPlayedEpochMillis = 1_766_331_000_000L, // 2025-12-21T15:30:00Z
                lifetimePlayCount = 18,
            ),
            songTotalPlayTimeMs = 5_040_000L, // 1h 24m
        )
        assertNotNull(stats)
        assertEquals(18, stats!!.playCount)
        assertEquals(5_040_000L, stats.totalPlayTimeMs)
        assertEquals(1_766_331_000_000L, stats.lastPlayedEpochMillis)

        assertNull(TrackDetailsMapper.formatListeningDuration(0L))
        assertEquals("45s", TrackDetailsMapper.formatListeningDuration(45_000L))
        assertEquals("4m 12s", TrackDetailsMapper.formatListeningDuration(252_000L))
        assertEquals("25m", TrackDetailsMapper.formatListeningDuration(1_500_000L))
        assertEquals("1h 24m", TrackDetailsMapper.formatListeningDuration(5_040_000L))
        assertEquals("2h", TrackDetailsMapper.formatListeningDuration(7_200_000L))

        val formattedItUtc = TrackDetailsMapper.formatLastPlayed(
            epochMillis = 1_766_331_000_000L,
            locale = Locale.ITALY,
            zoneId = ZoneId.of("UTC"),
        )
        val formattedItRome = TrackDetailsMapper.formatLastPlayed(
            epochMillis = 1_766_331_000_000L,
            locale = Locale.ITALY,
            zoneId = ZoneId.of("Europe/Rome"),
        )
        assertTrue("Expected formatted date to contain 2025: $formattedItUtc", formattedItUtc.contains("2025"))
        assertTrue("Expected formatted date to contain 15:30: $formattedItUtc", formattedItUtc.contains("15:30"))
        assertEquals(formattedItUtc, formattedItRome)

        assertEquals("-6.4 dB", TrackDetailsMapper.formatLoudnessDb(-6.42, Locale.US))
        assertEquals("-6,4 dB", TrackDetailsMapper.formatLoudnessDb(-6.42, Locale.ITALY))
        assertEquals("0.0 dB", TrackDetailsMapper.formatLoudnessDb(-0.0, Locale.US))
        assertEquals("0.0 dB", TrackDetailsMapper.formatLoudnessDb(-0.04, Locale.US))
        assertEquals("0,0 dB", TrackDetailsMapper.formatLoudnessDb(-0.0, Locale.ITALY))
    }

    @Test
    fun fallsBackFromInvalidLocalBpmAndHandlesNonFiniteEnergyAndLoudness() {
        val corruptLocalFeature = AlgoSongFeature(
            songId = "song-bad",
            energy = Double.NaN,
            bpm = 999.0,
            loudness = Double.NEGATIVE_INFINITY,
            mbid = null,
            sources = FeatureSource.LOCAL_AUDIO,
            status = 1,
            fetchedAt = 1_000L,
        )
        val djProfile = sampleDjProfile(
            bpm = 124.0,
            camelotKey = 7,
            keyConfidence = 0.6f,
        )

        val analysis = TrackDetailsMapper.resolveAudioAnalysis(
            feature = corruptLocalFeature,
            djProfile = djProfile,
            tags = emptyList(),
            formatLoudnessDb = Double.NaN,
        )

        assertNotNull(analysis)
        assertEquals(124, analysis!!.bpm)
        assertNotNull(analysis.energyPercent)
        assertTrue(analysis.energyPercent!! in 0..100)

        // NaN energy without any DJ fallback returns null instead of crashing on NaN.roundToInt().
        val nanOnly = TrackDetailsMapper.resolveAudioAnalysis(
            feature = corruptLocalFeature.copy(bpm = Double.NaN),
            djProfile = null,
            tags = emptyList(),
            formatLoudnessDb = Double.NaN,
        )
        assertNull(nanOnly)
    }

    private fun sampleDjProfile(
        bpm: Double?,
        camelotKey: Int,
        keyConfidence: Float,
        percCurve: ByteArray = byteArrayOf(120, 140.toByte(), 150.toByte()),
        energyCurve: ByteArray = byteArrayOf(160.toByte(), 180.toByte(), 200.toByte()),
        headLufs: Float? = -9.5f,
        tailLufs: Float? = -10.5f,
    ): DjTrackProfileEntity =
        DjTrackProfileEntity(
            mediaId = "song-1",
            schemaVersion = DjTrackProfileEntity.CURRENT_SCHEMA_VERSION,
            analyzedAt = 1_000L,
            durationMs = 210_000L,
            bpm = bpm,
            tailBpm = bpm,
            headBpm = bpm,
            tailBeatCount = 32,
            headBeatCount = 32,
            beatConfidence = 0.8f,
            gridJitterMs = 4f,
            tailFirstBeatSec = 0.5,
            headFirstBeatSec = 0.5,
            tailDownbeatMod4 = 0,
            headDownbeatMod4 = 0,
            firstAudibleMs = 0L,
            inVocalEntryMs = null,
            inFullDropMs = null,
            lastVocalEndMs = null,
            outMixableStartMs = null,
            tailQuietStartMs = null,
            naturalFadeSlopeDb = 0f,
            headLufs = headLufs,
            tailLufs = tailLufs,
            camelotKey = camelotKey,
            keyConfidence = keyConfidence,
            tailCurveStartMs = 0L,
            headCurveStartMs = 0L,
            tailChroma12 = ByteArray(12),
            headChroma12 = ByteArray(12),
            tailEnergyCurve = energyCurve,
            tailVocalCurve = ByteArray(3),
            tailPercCurve = percCurve,
            headEnergyCurve = energyCurve,
            headVocalCurve = ByteArray(3),
            headPercCurve = percCurve,
        )
}
