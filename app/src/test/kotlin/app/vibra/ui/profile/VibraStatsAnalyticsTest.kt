/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

import app.vibra.ui.theme.VibraNoir
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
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
}
