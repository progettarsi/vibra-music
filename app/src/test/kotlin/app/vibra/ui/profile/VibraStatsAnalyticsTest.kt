/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

import app.vibra.algo.db.AlgoSongTag
import app.vibra.algo.features.FeatureFetcher
import app.vibra.algo.features.FeatureSource
import app.vibra.ui.theme.VibraNoir
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraStatsAnalyticsTest {
    @Test
    fun `computeStreakDays counts consecutive days and breaks on gap`() {
        val today = LocalDate.of(2026, 11, 27)
        val t = today.toEpochDay()

        assertEquals(0, VibraStatsAnalytics.computeStreakDays(emptyList(), today))
        assertEquals(3, VibraStatsAnalytics.computeStreakDays(listOf(t, t - 1, t - 2, t - 4), today))
        assertEquals(2, VibraStatsAnalytics.computeStreakDays(listOf(t - 1, t - 2, t - 5), today))
        assertEquals(0, VibraStatsAnalytics.computeStreakDays(listOf(t - 2, t - 3), today))
    }

    @Test
    fun `computeWeeklyRhythm sums Mon-Sun minutes using UTC-encoded local millis`() {
        val friday = LocalDate.of(2026, 11, 27) // Friday
        val mondayMillis = LocalDateTime.of(2026, 11, 23, 23, 45).toInstant(ZoneOffset.UTC).toEpochMilli()
        val fridayMillis = LocalDateTime.of(2026, 11, 27, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val lastWeekMillis = LocalDateTime.of(2026, 11, 20, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        val rhythm =
            VibraStatsAnalytics.computeWeeklyRhythm(
                events =
                    listOf(
                        ListeningEventPoint("s1", mondayMillis, 180_000L), // 3 min on Mon
                        ListeningEventPoint("s2", fridayMillis, 600_000L), // 10 min on Fri
                        ListeningEventPoint("s3", lastWeekMillis, 900_000L), // ignored
                    ),
                today = friday,
            )

        assertEquals(listOf(3, 0, 0, 0, 10, 0, 0), rhythm.minutesByDay)
        assertEquals(4, rhythm.peakDayIndex)
        assertEquals(13, rhythm.totalMinutes)
    }

    @Test
    fun `computePeriodCounters counts unique tracks, new discoveries, and total minutes`() {
        val from = LocalDateTime.of(2026, 11, 20, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val old = LocalDateTime.of(2026, 11, 10, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val inPeriod1 = LocalDateTime.of(2026, 11, 22, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val inPeriod2 = LocalDateTime.of(2026, 11, 25, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        val counters =
            VibraStatsAnalytics.computePeriodCounters(
                events =
                    listOf(
                        ListeningEventPoint("s1", inPeriod1, 120_000L),
                        ListeningEventPoint("s1", inPeriod2, 60_000L),
                        ListeningEventPoint("s2", inPeriod2, 240_000L),
                    ),
                firstSeenBySong = mapOf("s1" to old, "s2" to inPeriod2),
                fromUtcMillis = from,
            )

        assertEquals(2, counters.tracksPlayed)
        assertEquals(1, counters.newDiscoveries)
        assertEquals(7, counters.totalMinutes)
    }

    @Test
    fun `chargeColor hits exact low, mid, and high anchors`() {
        assertEquals(VibraNoir.ChargeLow, VibraStatsAnalytics.chargeColor(0.05f))
        assertEquals(VibraNoir.ChargeLow, VibraStatsAnalytics.chargeColor(0.1f))
        assertEquals(VibraNoir.ChargeMid, VibraStatsAnalytics.chargeColor(0.5f))
        assertEquals(VibraNoir.ChargeHigh, VibraStatsAnalytics.chargeColor(1.0f))
    }

    @Test
    fun `resolveTopGenre prioritizes genre tags over mood tags and respects locale`() {
        val tags =
            listOf(
                AlgoSongTag("s1", "chill", 1.0, FeatureSource.LYRICS),
                AlgoSongTag("s1", "night", 1.0, FeatureSource.ACOUSTICBRAINZ),
                AlgoSongTag(FeatureFetcher.artistKey("a1"), "italian hip hop", 1.0, FeatureSource.MUSICBRAINZ),
                AlgoSongTag(FeatureFetcher.artistKey("a2"), "pop", 0.5, FeatureSource.MUSICBRAINZ),
            )
        assertEquals(
            "Hip Hop italiano",
            VibraStatsAnalytics.resolveTopGenre(
                songPlayTimeMs = mapOf("s1" to 600_000L),
                artistIdsRanked = listOf("a1", "a2"),
                tags = tags,
                locale = Locale.ITALIAN,
            ),
        )
        assertEquals(
            "Italian Hip Hop",
            VibraStatsAnalytics.resolveTopGenre(
                songPlayTimeMs = mapOf("s1" to 600_000L),
                artistIdsRanked = listOf("a1", "a2"),
                tags = tags,
                locale = Locale.ENGLISH,
            ),
        )
    }

    @Test
    fun `formatGenreDisplayName handles acronyms and hyphenated genres`() {
        assertEquals("R&B", VibraStatsAnalytics.formatGenreDisplayName("r&b", Locale.ITALIAN))
        assertEquals("Lo-Fi", VibraStatsAnalytics.formatGenreDisplayName("lo-fi", Locale.ENGLISH))
        assertEquals("EDM", VibraStatsAnalytics.formatGenreDisplayName("edm", Locale.ITALIAN))
        assertEquals("Drum & Bass", VibraStatsAnalytics.formatGenreDisplayName("drum and bass", Locale.ENGLISH))
    }

    @Test
    fun `wrapped palettes cover base coral plus violet green blue and magenta with valid LUT stops`() {
        assertEquals(
            listOf(
                StatsWrappedPalette.Coral,
                StatsWrappedPalette.Violet,
                StatsWrappedPalette.Green,
                StatsWrappedPalette.Blue,
                StatsWrappedPalette.Magenta,
            ),
            StatsWrappedPalette.entries,
        )
        for (palette in StatsWrappedPalette.entries) {
            assertEquals(0f, palette.lutStops.first().t, 0.001f)
            assertEquals(1f, palette.lutStops.last().t, 0.001f)
            for (i in 1 until palette.lutStops.size) {
                assertTrue(palette.lutStops[i].t > palette.lutStops[i - 1].t)
            }
        }
    }
}
