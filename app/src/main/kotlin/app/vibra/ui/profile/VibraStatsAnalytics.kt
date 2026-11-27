/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.vibra.ui.theme.VibraNoir
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

@Immutable
data class ListeningEventPoint(
    val songId: String,
    val timestampUtcMillis: Long,
    val playTimeMs: Long,
)

@Immutable
data class WeeklyRhythm(
    val minutesByDay: List<Int>, // 7 entries: Mon .. Sun
    val peakDayIndex: Int, // 0..6, or -1 if empty
    val totalMinutes: Int,
)

@Immutable
data class PeriodCounters(
    val tracksPlayed: Int,
    val newDiscoveries: Int,
    val totalMinutes: Int,
)

/**
 * Pure analytics functions for Profile & Statistics.
 * IMPORTANT: Event.timestamp stores user's local LocalDateTime encoded at ZoneOffset.UTC;
 * therefore all epoch-millis <-> LocalDate conversions MUST use ZoneOffset.UTC!
 */
object VibraStatsAnalytics {
    fun utcMillisToLocalDate(utcMillis: Long): LocalDate =
        Instant.ofEpochMilli(utcMillis).atOffset(ZoneOffset.UTC).toLocalDate()

    fun computeStreakDays(
        epochDaysDesc: List<Long>,
        today: LocalDate = LocalDate.now(),
    ): Int {
        if (epochDaysDesc.isEmpty()) return 0
        val distinct = epochDaysDesc.toHashSet()
        val todayEpoch = today.toEpochDay()
        var cursor =
            when {
                todayEpoch in distinct -> todayEpoch
                (todayEpoch - 1L) in distinct -> todayEpoch - 1L
                else -> return 0
            }
        var streak = 0
        while (cursor in distinct) {
            streak += 1
            cursor -= 1L
        }
        return streak
    }

    fun computeWeeklyRhythm(
        events: List<ListeningEventPoint>,
        today: LocalDate = LocalDate.now(),
    ): WeeklyRhythm {
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekEnd = weekStart.plusDays(6)
        val msByDay = LongArray(7)
        for (e in events) {
            val d = utcMillisToLocalDate(e.timestampUtcMillis)
            if (!d.isBefore(weekStart) && !d.isAfter(weekEnd)) {
                val idx = d.dayOfWeek.value - 1 // Mon=0 .. Sun=6
                msByDay[idx] += e.playTimeMs.coerceAtLeast(0L)
            }
        }
        val minutes = msByDay.map { (it / 60_000L).toInt() }
        val maxVal = minutes.maxOrNull() ?: 0
        val peak = if (maxVal > 0) minutes.indexOfFirst { it == maxVal } else -1
        return WeeklyRhythm(
            minutesByDay = minutes,
            peakDayIndex = peak,
            totalMinutes = minutes.sum(),
        )
    }

    fun computePeriodCounters(
        events: List<ListeningEventPoint>,
        firstSeenBySong: Map<String, Long>,
        fromUtcMillis: Long,
    ): PeriodCounters {
        val uniqueSongs = HashSet<String>()
        var totalMs = 0L
        for (e in events) {
            if (e.timestampUtcMillis >= fromUtcMillis) {
                uniqueSongs.add(e.songId)
                totalMs += e.playTimeMs.coerceAtLeast(0L)
            }
        }
        val discoveries =
            uniqueSongs.count { songId ->
                val first = firstSeenBySong[songId] ?: return@count false
                first >= fromUtcMillis
            }
        return PeriodCounters(
            tracksPlayed = uniqueSongs.size,
            newDiscoveries = discoveries,
            totalMinutes = (totalMs / 60_000L).toInt(),
        )
    }

    /** DESIGN.md §9 exception #2: Statistics charge progression (10% / 50% / 100%). */
    fun chargeColor(progress: Float): Color {
        val p = progress.coerceIn(0f, 1f)
        return when {
            p <= 0.1f -> VibraNoir.ChargeLow
            p <= 0.5f -> lerp(VibraNoir.ChargeLow, VibraNoir.ChargeMid, (p - 0.1f) / 0.4f)
            else -> lerp(VibraNoir.ChargeMid, VibraNoir.ChargeHigh, (p - 0.5f) / 0.5f)
        }
    }
}
