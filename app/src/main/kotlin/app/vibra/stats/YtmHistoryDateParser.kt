/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.stats

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Represents the coarse calendar window corresponding to a YouTube Music `FEmusic_history` section
 * header (e.g. "Today", "Oggi", "Yesterday", "This week", "November", "October 2025").
 */
data class HistoryTimeBucket(
    val key: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
) {
    val startUtcMs: Long
        get() = start.toInstant(ZoneOffset.UTC).toEpochMilli()

    val endUtcMs: Long
        get() = end.toInstant(ZoneOffset.UTC).toEpochMilli()

    /**
     * Deterministic timestamp inside `[start, end]` for the `indexInBucket`-th item (newest first),
     * spaced by 3 minutes backwards from `end` while staying clamped inside `[start, end]`.
     */
    fun timestampForItem(indexInBucket: Int): LocalDateTime {
        val offsetSeconds = (indexInBucket.coerceAtLeast(0).toLong() + 1L) * 180L
        val candidate = end.minusSeconds(offsetSeconds)
        return if (candidate.isBefore(start)) start else candidate
    }
}

/**
 * Parses localized YouTube Music history section titles into calendar buckets so YTM history can
 * be stored in `event`, deduplicated against exact local/Last.fm plays, and aggregated in Stats
 * and Wrapped.
 */
object YtmHistoryDateParser {
    private val TODAY_LABELS = setOf("today", "oggi", "hoy", "aujourd'hui", "heute", "hoje")
    private val YESTERDAY_LABELS = setOf("yesterday", "ieri", "ayer", "hier", "gestern", "ontem")
    private val THIS_WEEK_LABELS =
        setOf(
            "this week",
            "earlier this week",
            "questa settimana",
            "all'inizio di questa settimana",
            "esta semana",
            "cette semaine",
            "diese woche",
        )
    private val LAST_WEEK_LABELS =
        setOf(
            "last week",
            "settimana scorsa",
            "la settimana scorsa",
            "la semana pasada",
            "semana pasada",
            "semaine derniere",
            "letzte woche",
            "semana passada",
        )
    private val THIS_MONTH_LABELS = setOf("this month", "earlier this month", "questo mese", "este mes", "ce mois-ci", "diesen monat")
    private val LAST_MONTH_LABELS =
        setOf(
            "last month",
            "mese scorso",
            "il mese scorso",
            "el mes pasado",
            "mes pasado",
            "mois dernier",
            "letzten monat",
            "mes passado",
        )

    private val WEEKDAY_MAP: Map<String, DayOfWeek> =
        mapOf(
            "monday" to DayOfWeek.MONDAY, "lunedi" to DayOfWeek.MONDAY, "lunes" to DayOfWeek.MONDAY,
            "lundi" to DayOfWeek.MONDAY, "montag" to DayOfWeek.MONDAY, "segunda" to DayOfWeek.MONDAY,
            "tuesday" to DayOfWeek.TUESDAY, "martedi" to DayOfWeek.TUESDAY, "martes" to DayOfWeek.TUESDAY,
            "mardi" to DayOfWeek.TUESDAY, "dienstag" to DayOfWeek.TUESDAY, "terca" to DayOfWeek.TUESDAY,
            "wednesday" to DayOfWeek.WEDNESDAY, "mercoledi" to DayOfWeek.WEDNESDAY, "miercoles" to DayOfWeek.WEDNESDAY,
            "mercredi" to DayOfWeek.WEDNESDAY, "mittwoch" to DayOfWeek.WEDNESDAY, "quarta" to DayOfWeek.WEDNESDAY,
            "thursday" to DayOfWeek.THURSDAY, "giovedi" to DayOfWeek.THURSDAY, "jueves" to DayOfWeek.THURSDAY,
            "jeudi" to DayOfWeek.THURSDAY, "donnerstag" to DayOfWeek.THURSDAY, "quinta" to DayOfWeek.THURSDAY,
            "friday" to DayOfWeek.FRIDAY, "venerdi" to DayOfWeek.FRIDAY, "viernes" to DayOfWeek.FRIDAY,
            "vendredi" to DayOfWeek.FRIDAY, "freitag" to DayOfWeek.FRIDAY, "sexta" to DayOfWeek.FRIDAY,
            "saturday" to DayOfWeek.SATURDAY, "sabato" to DayOfWeek.SATURDAY, "sabado" to DayOfWeek.SATURDAY,
            "samedi" to DayOfWeek.SATURDAY, "samstag" to DayOfWeek.SATURDAY,
            "sunday" to DayOfWeek.SUNDAY, "domenica" to DayOfWeek.SUNDAY, "domingo" to DayOfWeek.SUNDAY,
            "dimanche" to DayOfWeek.SUNDAY, "sonntag" to DayOfWeek.SUNDAY,
        )

    private val MONTH_MAP: Map<String, Month> =
        mapOf(
            // English
            "january" to Month.JANUARY, "jan" to Month.JANUARY,
            "february" to Month.FEBRUARY, "feb" to Month.FEBRUARY,
            "march" to Month.MARCH, "mar" to Month.MARCH,
            "april" to Month.APRIL, "apr" to Month.APRIL,
            "may" to Month.MAY,
            "june" to Month.JUNE, "jun" to Month.JUNE,
            "july" to Month.JULY, "jul" to Month.JULY,
            "august" to Month.AUGUST, "aug" to Month.AUGUST,
            "september" to Month.SEPTEMBER, "sep" to Month.SEPTEMBER, "sept" to Month.SEPTEMBER,
            "october" to Month.OCTOBER, "oct" to Month.OCTOBER,
            "november" to Month.NOVEMBER, "nov" to Month.NOVEMBER,
            "december" to Month.DECEMBER, "dec" to Month.DECEMBER,
            // Italian
            "gennaio" to Month.JANUARY, "gen" to Month.JANUARY,
            "febbraio" to Month.FEBRUARY,
            "marzo" to Month.MARCH,
            "aprile" to Month.APRIL,
            "maggio" to Month.MAY, "mag" to Month.MAY,
            "giugno" to Month.JUNE, "giu" to Month.JUNE,
            "luglio" to Month.JULY, "lug" to Month.JULY,
            "agosto" to Month.AUGUST, "ago" to Month.AUGUST,
            "settembre" to Month.SEPTEMBER, "set" to Month.SEPTEMBER,
            "ottobre" to Month.OCTOBER, "ott" to Month.OCTOBER,
            "novembre" to Month.NOVEMBER,
            "dicembre" to Month.DECEMBER, "dic" to Month.DECEMBER,
            // Spanish
            "enero" to Month.JANUARY,
            "febrero" to Month.FEBRUARY,
            "abril" to Month.APRIL,
            "mayo" to Month.MAY,
            "junio" to Month.JUNE,
            "julio" to Month.JULY,
            "septiembre" to Month.SEPTEMBER,
            "octubre" to Month.OCTOBER,
            "noviembre" to Month.NOVEMBER,
            "diciembre" to Month.DECEMBER,
            // French
            "janvier" to Month.JANUARY,
            "fevrier" to Month.FEBRUARY,
            "mars" to Month.MARCH,
            "avril" to Month.APRIL,
            "mai" to Month.MAY,
            "juin" to Month.JUNE,
            "juillet" to Month.JULY,
            "aout" to Month.AUGUST,
            "septembre" to Month.SEPTEMBER,
            "octobre" to Month.OCTOBER,
            "decembre" to Month.DECEMBER,
            // German
            "januar" to Month.JANUARY,
            "februar" to Month.FEBRUARY,
            "marz" to Month.MARCH,
            "juni" to Month.JUNE,
            "juli" to Month.JULY,
            "oktober" to Month.OCTOBER,
            "dezember" to Month.DECEMBER,
            // Portuguese
            "janeiro" to Month.JANUARY,
            "fevereiro" to Month.FEBRUARY,
            "marco" to Month.MARCH,
            "maio" to Month.MAY,
            "junho" to Month.JUNE,
            "julho" to Month.JULY,
            "setembro" to Month.SEPTEMBER,
            "outubro" to Month.OCTOBER,
            "novembro" to Month.NOVEMBER,
            "dezembro" to Month.DECEMBER,
        )

    private val YEAR_REGEX = Regex("""\b(20\d{2})\b""")

    fun parseSectionTitle(
        rawTitle: String,
        now: LocalDateTime = LocalDateTime.now(),
        fallbackSectionIndex: Int = 0,
    ): HistoryTimeBucket {
        val norm = normalize(rawTitle)
        val today = now.toLocalDate()
        val endOfToday = now.coerceAtMost(today.atTime(LocalTime.MAX))

        return when {
            norm in TODAY_LABELS ->
                HistoryTimeBucket(
                    key = "day:${today}",
                    start = today.atStartOfDay(),
                    end = endOfToday,
                )

            norm in YESTERDAY_LABELS -> {
                val yesterday = today.minusDays(1)
                HistoryTimeBucket(
                    key = "day:${yesterday}",
                    start = yesterday.atStartOfDay(),
                    end = yesterday.atTime(23, 59, 59),
                )
            }

            norm in THIS_WEEK_LABELS -> {
                val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val endDay = today.minusDays(2).coerceAtLeast(monday)
                HistoryTimeBucket(
                    key = "week:${monday}",
                    start = monday.atStartOfDay(),
                    end = endDay.atTime(23, 59, 59).coerceAtMost(endOfToday),
                )
            }

            norm in LAST_WEEK_LABELS -> {
                val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val lastMonday = thisMonday.minusWeeks(1)
                val lastSunday = thisMonday.minusDays(1)
                HistoryTimeBucket(
                    key = "week:${lastMonday}",
                    start = lastMonday.atStartOfDay(),
                    end = lastSunday.atTime(23, 59, 59),
                )
            }

            norm in THIS_MONTH_LABELS -> {
                val ym = YearMonth.from(today)
                HistoryTimeBucket(
                    key = "month:${ym}",
                    start = ym.atDay(1).atStartOfDay(),
                    end = endOfToday,
                )
            }

            norm in LAST_MONTH_LABELS -> {
                val ym = YearMonth.from(today).minusMonths(1)
                HistoryTimeBucket(
                    key = "month:${ym}",
                    start = ym.atDay(1).atStartOfDay(),
                    end = ym.atEndOfMonth().atTime(23, 59, 59),
                )
            }

            norm in WEEKDAY_MAP -> {
                val targetDow = WEEKDAY_MAP.getValue(norm)
                val targetDate = today.with(TemporalAdjusters.previous(targetDow))
                HistoryTimeBucket(
                    key = "day:${targetDate}",
                    start = targetDate.atStartOfDay(),
                    end = targetDate.atTime(23, 59, 59),
                )
            }

            else -> parseMonthOrYearBucket(norm, today, endOfToday, fallbackSectionIndex)
        }
    }

    private fun parseMonthOrYearBucket(
        norm: String,
        today: LocalDate,
        endOfToday: LocalDateTime,
        fallbackSectionIndex: Int,
    ): HistoryTimeBucket {
        val explicitYear = YEAR_REGEX.find(norm)?.groupValues?.get(1)?.toIntOrNull()
        val tokens = norm.split(' ', '-', '/', ',', '.').filter { it.isNotBlank() }
        val matchedMonth = tokens.firstNotNullOfOrNull { MONTH_MAP[it] }

        if (matchedMonth != null) {
            val year =
                explicitYear
                    ?: if (matchedMonth.value > today.monthValue) today.year - 1 else today.year
            val ym = YearMonth.of(year, matchedMonth)
            val end =
                if (ym == YearMonth.from(today)) {
                    endOfToday
                } else {
                    ym.atEndOfMonth().atTime(23, 59, 59)
                }
            return HistoryTimeBucket(
                key = "month:${ym}",
                start = ym.atDay(1).atStartOfDay(),
                end = end,
            )
        }

        if (explicitYear != null) {
            val start = LocalDate.of(explicitYear, 1, 1).atStartOfDay()
            val end =
                if (explicitYear == today.year) {
                    endOfToday
                } else {
                    LocalDate.of(explicitYear, 12, 31).atTime(23, 59, 59)
                }
            return HistoryTimeBucket(
                key = "year:$explicitYear",
                start = start,
                end = end,
            )
        }

        // Unknown/untranslated header: fall back to a deterministic past month bucket.
        val fallbackYm = YearMonth.from(today).minusMonths(fallbackSectionIndex.coerceAtLeast(1).toLong())
        return HistoryTimeBucket(
            key = "fallback:${fallbackYm}",
            start = fallbackYm.atDay(1).atStartOfDay(),
            end = fallbackYm.atEndOfMonth().atTime(23, 59, 59),
        )
    }

    private fun normalize(raw: String): String =
        Normalizer
            .normalize(raw.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
}
