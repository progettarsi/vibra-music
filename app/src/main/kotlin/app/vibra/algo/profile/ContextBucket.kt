/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Bucket 0 means "any time"; 1..8 are four parts of the day on working days, then on days off. */
const val GLOBAL_BUCKET = 0
const val BUCKET_COUNT = 9

/**
 * Morning 06–11, day 11–17, evening 17–22, night 22–06. A night belongs to the evening it follows,
 * so Friday and Saturday nights count as days off even after midnight.
 */
internal fun bucketOf(time: LocalDateTime): Int {
    val part =
        when (time.hour) {
            in 6..10 -> 0
            in 11..16 -> 1
            in 17..21 -> 2
            else -> 3
        }
    val day = time.minusHours(6).dayOfWeek
    val off =
        if (part == 3) day == DayOfWeek.FRIDAY || day == DayOfWeek.SATURDAY
        else day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
    return 1 + part + if (off) 4 else 0
}

internal fun bucketOf(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): Int =
    bucketOf(LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone))

/**
 * The history table stores the wall clock as if it were UTC. This reads the wall clock back and
 * gives the real instant too.
 */
internal fun historyWallClock(stored: Long): LocalDateTime =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(stored), ZoneOffset.UTC)

internal fun historyInstant(stored: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    historyWallClock(stored).atZone(zone).toInstant().toEpochMilli()
