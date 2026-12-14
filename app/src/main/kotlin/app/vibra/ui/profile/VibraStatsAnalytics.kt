/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.vibra.algo.db.AlgoSongTag
import app.vibra.algo.features.FeatureFetcher
import app.vibra.algo.features.FeatureSource
import app.vibra.ui.theme.VibraNoir
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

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

@Immutable
data class ListeningRhythmBar(
    val shortLabel: String,
    val detailLabel: String,
    val minutes: Int,
    val isToday: Boolean = false,
)

@Immutable
data class PeriodRhythm(
    val bars: List<ListeningRhythmBar>,
    val peakIndex: Int,
    val totalMinutes: Int,
)

/**
 * Pure analytics functions for Profile & Statistics.
 * IMPORTANT: Event.timestamp stores user's local LocalDateTime encoded at ZoneOffset.UTC;
 * therefore all epoch-millis <-> LocalDate conversions MUST use ZoneOffset.UTC!
 */
object VibraStatsAnalytics {
    /** Single unified ms -> minutes rounding used across Profile and Stats (zero drift). */
    fun msToMinutes(ms: Long): Int = (ms.coerceAtLeast(0L) / 60_000L).toInt()

    /**
     * Human, compact listening duration without redundant repetition:
     * e.g. `0 min`, `45 min`, `2h`, `3h 51m`.
     */
    fun formatCompactDuration(minutes: Int): String {
        val safe = minutes.coerceAtLeast(0)
        if (safe < 60) return "$safe min"
        val hours = safe / 60
        val rem = safe % 60
        return if (rem == 0) "${hours}h" else "${hours}h ${rem}m"
    }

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

    /**
     * Period-aware 7-bar listening rhythm aligned 1:1 with the selected [StatsPeriod]:
     * - [StatsPeriod.Week]: rolling 7 days ending on [today] (last bar = today).
     * - [StatsPeriod.Month] / [StatsPeriod.Year] / [StatsPeriod.AllTime]: Monday..Sunday
     *   day-of-week distribution across the selected period so bar heights morph smoothly
     *   in place without changing bar count.
     */
    fun computePeriodRhythm(
        events: List<ListeningEventPoint>,
        period: StatsPeriod,
        today: LocalDate = LocalDate.now(),
        locale: Locale = Locale.getDefault(),
    ): PeriodRhythm {
        val bars =
            if (period == StatsPeriod.Week) {
                val startDay = today.minusDays(6)
                val msByOffset = LongArray(7)
                for (e in events) {
                    val d = utcMillisToLocalDate(e.timestampUtcMillis)
                    val offset = (d.toEpochDay() - startDay.toEpochDay()).toInt()
                    if (offset in 0..6) {
                        msByOffset[offset] += e.playTimeMs.coerceAtLeast(0L)
                    }
                }
                List(7) { offset ->
                    val date = startDay.plusDays(offset.toLong())
                    val dow = date.dayOfWeek
                    ListeningRhythmBar(
                        shortLabel = dow.getDisplayName(TextStyle.NARROW, locale).uppercase(locale),
                        detailLabel =
                            dow.getDisplayName(TextStyle.SHORT, locale).replaceFirstChar { ch ->
                                if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
                            },
                        minutes = msToMinutes(msByOffset[offset]),
                        isToday = date == today,
                    )
                }
            } else {
                val msByDow = LongArray(7)
                for (e in events) {
                    val d = utcMillisToLocalDate(e.timestampUtcMillis)
                    val idx = d.dayOfWeek.value - 1 // Mon=0 .. Sun=6
                    msByDow[idx] += e.playTimeMs.coerceAtLeast(0L)
                }
                List(7) { idx ->
                    val dow = DayOfWeek.of(idx + 1)
                    ListeningRhythmBar(
                        shortLabel = dow.getDisplayName(TextStyle.NARROW, locale).uppercase(locale),
                        detailLabel =
                            dow.getDisplayName(TextStyle.SHORT, locale).replaceFirstChar { ch ->
                                if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
                            },
                        minutes = msToMinutes(msByDow[idx]),
                        isToday = false,
                    )
                }
            }
        val maxMinutes = bars.maxOfOrNull { it.minutes } ?: 0
        val peakIndex = if (maxMinutes > 0) bars.indexOfFirst { it.minutes == maxMinutes } else -1
        return PeriodRhythm(
            bars = bars,
            peakIndex = peakIndex,
            totalMinutes = bars.sumOf { it.minutes },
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

    /** Mood and circadian tags excluded when selecting a musical genre (unless no real genre tag exists). */
    private val nonGenreTags =
        setOf(
            "sleep", "chill", "focus", "workout", "energy", "party", "aggressive",
            "romance", "sad", "feelgood", "commute", "night", "morning", "afternoon",
            "evening", "late night", "happy", "relaxed", "driving", "study",
        )

    /**
     * Resolves the user's top musical genre from persisted [AlgoSongTag] entries, weighted by
     * listening time per song and top-artist ranking. Prefers MusicBrainz & YouTube genre tags
     * over pure mood/circadian tags.
     */
    fun resolveTopGenre(
        songPlayTimeMs: Map<String, Long>,
        artistIdsRanked: List<String>,
        tags: List<AlgoSongTag>,
        locale: Locale = Locale.getDefault(),
    ): String? {
        if (tags.isEmpty()) return null
        val artistRankWeight =
            artistIdsRanked
                .mapIndexed { idx, id -> FeatureFetcher.artistKey(id) to (1.0 / (1.0 + idx * 0.45)) }
                .toMap()
        val maxSongMs = songPlayTimeMs.values.maxOrNull()?.coerceAtLeast(1L)?.toDouble() ?: 1.0

        val genreScores = LinkedHashMap<String, Double>()
        val fallbackMoodScores = LinkedHashMap<String, Double>()

        for (row in tags) {
            val cleaned = row.tag.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
            if (cleaned.length < 2) continue
            val entityWeight =
                artistRankWeight[row.songId]
                    ?: songPlayTimeMs[row.songId]?.let { (it.coerceAtLeast(1L).toDouble() / maxSongMs).coerceIn(0.15, 1.0) }
                    ?: 0.25
            val sourceMultiplier =
                when (row.source) {
                    FeatureSource.MUSICBRAINZ -> 1.6
                    FeatureSource.YOUTUBE -> 1.1
                    FeatureSource.ACOUSTICBRAINZ -> 0.6
                    else -> 0.35
                }
            val score = row.weight.coerceIn(0.05, 1.0) * entityWeight * sourceMultiplier
            if (cleaned in nonGenreTags || row.source == FeatureSource.LYRICS) {
                fallbackMoodScores[cleaned] = (fallbackMoodScores[cleaned] ?: 0.0) + score
            } else {
                genreScores[cleaned] = (genreScores[cleaned] ?: 0.0) + score
            }
        }

        val winner =
            genreScores.maxByOrNull { it.value }?.key
                ?: fallbackMoodScores.maxByOrNull { it.value }?.key
                ?: return null
        return formatGenreDisplayName(winner, locale)
    }

    /** Formats a raw MusicBrainz / Spotify / YouTube genre string cleanly for display on the Wrapped card. */
    fun formatGenreDisplayName(
        raw: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        val norm = raw.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        if (norm.isEmpty()) return ""
        val isItalian = locale.language.equals("it", ignoreCase = true)

        // Curated high-frequency canonical genres matching Spotify Wrapped capitalization
        val exact =
            when (norm) {
                "hip hop", "hip-hop", "hiphop" -> "Hip Hop"
                "italian hip hop", "italian hip-hop", "italian rap", "hip hop italiano", "rap italiano" ->
                    if (isItalian) "Hip Hop italiano" else "Italian Hip Hop"
                "italian pop", "pop italiano" -> if (isItalian) "Pop italiano" else "Italian Pop"
                "italian trap", "trap italiana", "trap italiano" -> if (isItalian) "Trap italiana" else "Italian Trap"
                "italian indie", "indie italiano" -> if (isItalian) "Indie italiano" else "Italian Indie"
                "italian rock", "rock italiano" -> if (isItalian) "Rock italiano" else "Italian Rock"
                "r&b", "rnb", "rhythm and blues" -> "R&B"
                "edm" -> "EDM"
                "k-pop", "kpop" -> "K-Pop"
                "j-pop", "jpop" -> "J-Pop"
                "lo-fi", "lofi" -> "Lo-Fi"
                "drum and bass", "dnb" -> "Drum & Bass"
                "electronic", "elettronica" -> if (isItalian) "Elettronica" else "Electronic"
                "classical", "classica" -> if (isItalian) "Classica" else "Classical"
                "alternative rock" -> "Alt Rock"
                "indie pop" -> "Indie Pop"
                "indie rock" -> "Indie Rock"
                "pop rap" -> "Pop Rap"
                "trap" -> "Trap"
                "rap" -> "Rap"
                "pop" -> "Pop"
                "rock" -> "Rock"
                "indie" -> "Indie"
                "house" -> "House"
                "techno" -> "Techno"
                "reggaeton" -> "Reggaeton"
                "metal", "heavy metal" -> "Metal"
                "jazz" -> "Jazz"
                "soul" -> "Soul"
                "funk" -> "Funk"
                "punk" -> "Punk"
                "folk" -> "Folk"
                "latin", "musica latina" -> if (isItalian) "Latina" else "Latin"
                "soundtrack", "colonne sonore" -> if (isItalian) "Colonne sonore" else "Soundtrack"
                else -> null
            }
        if (exact != null) return exact

        return norm
            .split(" ")
            .joinToString(" ") { word ->
                when (word) {
                    "and", "&" -> "&"
                    "r&b" -> "R&B"
                    "edm" -> "EDM"
                    "uk" -> "UK"
                    "us" -> "US"
                    else ->
                        word.split("-").joinToString("-") { part ->
                            part.replaceFirstChar { ch ->
                                if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
                            }
                        }
                }
            }
    }
}
