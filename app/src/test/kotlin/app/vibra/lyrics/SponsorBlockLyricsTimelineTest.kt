/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics

import moe.rukamori.archivetune.sponsorblock.SponsorBlockSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorBlockLyricsTimelineTest {
    @Test
    fun emptyTimeline_isIdentity() {
        val timeline = SponsorBlockLyricsTimeline.from(emptyList())
        assertTrue(timeline.isEmpty)
        assertEquals(0L, timeline.totalSkippedMs)
        assertEquals(42_000L, timeline.toLyricsPositionMs(42_000L))
        assertEquals(42_000L, timeline.toPlayerPositionMs(42_000L))
        assertEquals(200_000L, timeline.toLyricsDurationMs(200_000L))
        assertFalse(timeline.isInsideSkippedSegment(10_000L))
        assertFalse(timeline.shouldApplyToLyrics(200_000L, 180_000L))
    }

    @Test
    fun skippedIntro_offsetsLyricsAndSeekTarget() {
        val timeline =
            SponsorBlockLyricsTimeline.from(
                listOf(SponsorBlockSegment(startMs = 0L, endMs = 30_000L)),
            )

        // Inside the skipped intro (before skip fires or during scrub): stays clamped at 0ms.
        assertTrue(timeline.isInsideSkippedSegment(0L))
        assertTrue(timeline.isInsideSkippedSegment(15_000L))
        assertEquals(0L, timeline.toLyricsPositionMs(0L))
        assertEquals(0L, timeline.toLyricsPositionMs(15_000L))

        // Right after SponsorBlock skips to 30_000ms: song starts at 0ms.
        assertFalse(timeline.isInsideSkippedSegment(30_000L))
        assertEquals(0L, timeline.toLyricsPositionMs(30_000L))
        assertEquals(12_000L, timeline.toLyricsPositionMs(42_000L))

        // Clicking a lyric at 12_000ms seeks to 42_000ms in the video, not inside the skipped intro.
        assertEquals(30_000L, timeline.toPlayerPositionMs(0L))
        assertEquals(42_000L, timeline.toPlayerPositionMs(12_000L))
        assertEquals(240_000L, timeline.toLyricsDurationMs(270_000L))
    }

    @Test
    fun introMidSongSkitAndOutro_areContinuousAndBijective() {
        val timeline =
            SponsorBlockLyricsTimeline.from(
                listOf(
                    SponsorBlockSegment(startMs = 0L, endMs = 30_000L),
                    SponsorBlockSegment(startMs = 120_000L, endMs = 135_000L),
                    SponsorBlockSegment(startMs = 285_000L, endMs = 315_000L),
                ),
            )

        assertEquals(75_000L, timeline.totalSkippedMs)
        assertEquals(240_000L, timeline.toLyricsDurationMs(315_000L))

        // Before mid-song skit
        assertEquals(89_500L, timeline.toLyricsPositionMs(119_500L))
        assertEquals(90_000L, timeline.toLyricsPositionMs(120_000L))

        // Inside mid-song skit: holds smoothly at seam (90_000ms)
        assertTrue(timeline.isInsideSkippedSegment(127_000L))
        assertEquals(90_000L, timeline.toLyricsPositionMs(127_000L))

        // Right after mid-song skit: resumes seamlessly from 90_000ms
        assertFalse(timeline.isInsideSkippedSegment(135_000L))
        assertEquals(90_000L, timeline.toLyricsPositionMs(135_000L))
        assertEquals(100_000L, timeline.toLyricsPositionMs(145_000L))

        // Inside outro: clamps at playable end (240_000ms)
        assertEquals(240_000L, timeline.toLyricsPositionMs(300_000L))

        // Round-trip bijection across all musical timestamps
        val samples = listOf(0L, 12_000L, 89_999L, 90_000L, 100_000L, 239_000L)
        for (lyricsMs in samples) {
            val playerMs = timeline.toPlayerPositionMs(lyricsMs, maxDurationMs = 315_000L)
            assertFalse("Seek target $playerMs must not land inside a skipped segment", timeline.isInsideSkippedSegment(playerMs))
            assertEquals(lyricsMs, timeline.toLyricsPositionMs(playerMs))
        }
    }

    @Test
    fun unsortedAndOverlappingSegments_areNormalizedAndMerged() {
        val timeline =
            SponsorBlockLyricsTimeline.from(
                listOf(
                    SponsorBlockSegment(startMs = 15_000L, endMs = 30_000L),
                    SponsorBlockSegment(startMs = 0L, endMs = 20_000L),
                    SponsorBlockSegment(startMs = 50_000L, endMs = 50_000L), // zero-length ignored
                ),
            )

        assertEquals(30_000L, timeline.totalSkippedMs)
        assertEquals(10_000L, timeline.toLyricsPositionMs(40_000L))
        assertEquals(40_000L, timeline.toPlayerPositionMs(10_000L))
    }

    @Test
    fun shouldApplyToLyrics_distinguishesStudioAlignedFromVideoAlignedSubtitles() {
        val timeline =
            SponsorBlockLyricsTimeline.from(
                listOf(SponsorBlockSegment(startMs = 0L, endMs = 30_000L)),
            )

        // Video 270s, intro 30s -> playable musical duration = 240s.
        // Studio lyrics ending at 235s -> apply adjustment.
        assertTrue(timeline.shouldApplyToLyrics(videoDurationMs = 270_000L, lastVocalStartMs = 235_000L))

        // Video-aligned YouTube Subtitles ending at 262s (> 240s + 4s tolerance) -> do NOT shift.
        assertFalse(timeline.shouldApplyToLyrics(videoDurationMs = 270_000L, lastVocalStartMs = 262_000L))

        // Unknown duration or unknown lyrics end -> default to applying adjustment.
        assertTrue(timeline.shouldApplyToLyrics(videoDurationMs = 0L, lastVocalStartMs = 235_000L))
        assertTrue(timeline.shouldApplyToLyrics(videoDurationMs = 270_000L, lastVocalStartMs = 0L))
    }

    @Test
    fun segmentPastVideoDuration_isClippedWhenComputingPlayableDuration() {
        val timeline =
            SponsorBlockLyricsTimeline.from(
                listOf(
                    SponsorBlockSegment(startMs = 0L, endMs = 10_000L),
                    SponsorBlockSegment(startMs = 200_000L, endMs = 220_000L),
                ),
            )
        // Video reports 210s -> only 10s of outro actually lies within the video.
        assertEquals(20_000L, timeline.totalSkippedWithin(210_000L))
        assertEquals(190_000L, timeline.toLyricsDurationMs(210_000L))
    }
}
