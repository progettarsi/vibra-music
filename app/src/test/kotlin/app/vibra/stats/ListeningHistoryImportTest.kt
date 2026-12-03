/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.stats

import app.vibra.stats.db.EventDedupeRow
import app.vibra.stats.db.EventSource
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.lastfm.models.LastFmRecentTracksResponse
import moe.rukamori.archivetune.lastfm.models.LastFmTopArtistsResponse
import moe.rukamori.archivetune.lastfm.models.LastFmTopTracksResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class ListeningHistoryImportTest {
    private val fixedNow = LocalDateTime.of(2026, 6, 17, 15, 30, 0) // Wednesday, June 17, 2026
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    @Test
    fun `parses localized today, yesterday, weekdays, and dotted month titles`() {
        val todayIt = YtmHistoryDateParser.parseSectionTitle("Oggi", now = fixedNow)
        val todayEn = YtmHistoryDateParser.parseSectionTitle("Today", now = fixedNow)
        assertEquals("day:2026-06-17", todayIt.key)
        assertEquals(todayEn.key, todayIt.key)
        assertEquals(LocalDate.of(2026, 6, 17), todayIt.start.toLocalDate())
        assertEquals(fixedNow, todayIt.end)

        val yesterdayIt = YtmHistoryDateParser.parseSectionTitle("Ieri", now = fixedNow)
        val yesterdayEn = YtmHistoryDateParser.parseSectionTitle("Yesterday", now = fixedNow)
        assertEquals("day:2026-06-16", yesterdayIt.key)
        assertEquals(yesterdayEn.key, yesterdayIt.key)

        // Wednesday June 17 -> previous Monday is June 15
        val mondayIt = YtmHistoryDateParser.parseSectionTitle("Lunedì", now = fixedNow)
        val mondayEn = YtmHistoryDateParser.parseSectionTitle("Monday", now = fixedNow)
        assertEquals("day:2026-06-15", mondayIt.key)
        assertEquals(mondayEn.key, mondayIt.key)

        val dottedMonth = YtmHistoryDateParser.parseSectionTitle("nov. 2025", now = fixedNow)
        assertEquals("month:2025-11", dottedMonth.key)

        val earlierWeek = YtmHistoryDateParser.parseSectionTitle("All'inizio di questa settimana", now = fixedNow)
        assertEquals("week:2026-06-15", earlierWeek.key)
    }

    @Test
    fun `parses last week, last month, and named months with year rollover`() {
        val lastWeek = YtmHistoryDateParser.parseSectionTitle("Settimana scorsa", now = fixedNow)
        assertEquals("week:2026-06-08", lastWeek.key)
        assertEquals(LocalDate.of(2026, 6, 8), lastWeek.start.toLocalDate())
        assertEquals(LocalDate.of(2026, 6, 14), lastWeek.end.toLocalDate())

        val lastMonth = YtmHistoryDateParser.parseSectionTitle("Mese scorso", now = fixedNow)
        assertEquals("month:2026-05", lastMonth.key)

        val november = YtmHistoryDateParser.parseSectionTitle("Novembre", now = fixedNow)
        assertEquals("month:2025-11", november.key)

        val march2024 = YtmHistoryDateParser.parseSectionTitle("March 2024", now = fixedNow)
        assertEquals("month:2024-03", march2024.key)
    }

    @Test
    fun `bucket item timestamps stay inside bounds and preserve newest-first order`() {
        val bucket = YtmHistoryDateParser.parseSectionTitle("Ieri", now = fixedNow)
        val t0 = bucket.timestampForItem(0)
        val t1 = bucket.timestampForItem(1)
        val tVeryOld = bucket.timestampForItem(10_000)

        assertTrue(t0.isAfter(t1))
        assertFalse(t0.isAfter(bucket.end))
        assertFalse(tVeryOld.isBefore(bucket.start))
    }

    @Test
    fun `wall-clock conversion aligns UTC scrobbles with local MusicService events in non-UTC timezones`() {
        // User in Europe/Rome (UTC+2 in summer) listens at 16:30 local time.
        // MusicService stores LocalDateTime.of(2026, 6, 17, 16, 30) serialized as UTC millis.
        val rome = ZoneId.of("Europe/Rome")
        val localListenStoredMs = LocalDateTime.of(2026, 6, 17, 16, 30, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val localEvent =
            EventDedupeRow(
                id = 10L,
                songId = "songRome",
                timestamp = localListenStoredMs,
                playTime = 200_000L,
                source = EventSource.LOCAL,
                externalKey = null,
            )

        // Last.fm / Spotify reports the same listen 45 seconds later in true UTC: 14:30:45Z.
        val externalInstant = Instant.parse("2026-06-17T14:30:45Z")
        val wallClock = EventDeduplicator.instantToWallClock(externalInstant, zone = rome)

        assertEquals(LocalDateTime.of(2026, 6, 17, 16, 30, 45), wallClock.localDateTime)
        assertFalse(
            EventDeduplicator.shouldInsertExactEvent(
                source = EventSource.LASTFM,
                externalKey = "lastfm:${externalInstant.epochSecond}:songRome",
                timestampMs = wallClock.storedTimestampMs,
                nearbyExisting = listOf(localEvent),
            ),
        )
    }

    @Test
    fun `exact event deduplicator suppresses duplicates within 5 min window for equal or higher precision`() {
        val baseMs = 1_780_000_000_000L
        val localPlay =
            EventDedupeRow(
                id = 1L,
                songId = "songA",
                timestamp = baseMs,
                source = EventSource.LOCAL,
                externalKey = null,
            )

        assertFalse(
            EventDeduplicator.shouldInsertExactEvent(
                source = EventSource.LASTFM,
                externalKey = "lastfm:${(baseMs + 120_000L) / 1000}:songA",
                timestampMs = baseMs + 120_000L,
                nearbyExisting = listOf(localPlay),
            ),
        )

        assertTrue(
            EventDeduplicator.shouldInsertExactEvent(
                source = EventSource.LASTFM,
                externalKey = "lastfm:${(baseMs + 600_000L) / 1000}:songA",
                timestampMs = baseMs + 600_000L,
                nearbyExisting = listOf(localPlay),
            ),
        )

        val lastFmPlay =
            EventDedupeRow(
                id = 2L,
                songId = "songA",
                timestamp = baseMs,
                source = EventSource.LASTFM,
                externalKey = "lastfm:${baseMs / 1000}:songA",
            )
        assertFalse(
            EventDeduplicator.shouldInsertExactEvent(
                source = EventSource.SPOTIFY_RECENT,
                externalKey = "spotify:${baseMs + 60_000L}:songA",
                timestampMs = baseMs + 60_000L,
                nearbyExisting = listOf(lastFmPlay),
            ),
        )

        val ytmCoarsePlay =
            EventDedupeRow(
                id = 3L,
                songId = "songA",
                timestamp = baseMs,
                source = EventSource.YTM_HISTORY,
                externalKey = "ytm:day:2026-06-17:songA:0",
            )
        assertTrue(
            EventDeduplicator.shouldInsertExactEvent(
                source = EventSource.LASTFM,
                externalKey = "lastfm:${baseMs / 1000}:songA",
                timestampMs = baseMs,
                nearbyExisting = listOf(ytmCoarsePlay),
            ),
        )
    }

    @Test
    fun `ytm bucket excess count is idempotent and respects high precision events`() {
        assertEquals(2, EventDeduplicator.ytmExcessCountToInsert(3, existingHighPrecisionCount = 1, existingYtmCount = 0))
        assertEquals(0, EventDeduplicator.ytmExcessCountToInsert(3, existingHighPrecisionCount = 1, existingYtmCount = 2))
        assertEquals(0, EventDeduplicator.ytmExcessCountToInsert(2, existingHighPrecisionCount = 5, existingYtmCount = 0))
    }

    @Test
    fun `multi-artist external track matcher handles featuring collaborations without duration`() {
        val score =
            EventDeduplicator.bestExternalTrackMatchScore(
                targetTitle = "Starboy",
                targetArtist = "Daft Punk",
                targetDurationMs = 0,
                candidateTitle = "Starboy",
                candidateArtists = listOf("The Weeknd", "Daft Punk"),
                candidateDurationSec = 230,
            )
        assertTrue("Expected high score for secondary artist match, got $score", score >= 0.85)
    }

    @Test
    fun `lastfm response models decode both single-object quirk and arrays without crashing`() {
        val singleTrackJson =
            """
            {
              "recenttracks": {
                "track": {
                  "name": "Error",
                  "artist": { "#text": "Test Artist" },
                  "date": { "uts": "1780000000" },
                  "image": { "#text": "https://img.example/a.jpg", "size": "large" }
                },
                "@attr": { "user": "augusto", "totalPages": "1", "page": "1", "total": "1" }
              }
            }
            """.trimIndent()
        val decodedSingle = json.decodeFromString<LastFmRecentTracksResponse>(singleTrackJson)
        assertEquals(1, decodedSingle.recenttracks.track.size)
        assertEquals("Error", decodedSingle.recenttracks.track.first().name)
        assertEquals(1780000000L, decodedSingle.recenttracks.track.first().timestampSeconds)
        assertEquals("https://img.example/a.jpg", decodedSingle.recenttracks.track.first().bestImageUrl)

        val emptyJson = """{"recenttracks":{"track":null}}"""
        val decodedEmpty = json.decodeFromString<LastFmRecentTracksResponse>(emptyJson)
        assertTrue(decodedEmpty.recenttracks.track.isEmpty())

        val singleTopTrack =
            """{"toptracks":{"track":{"name":"One","playcount":"42","artist":{"name":"Artist"},"@attr":{"rank":"1"}}}}"""
        assertEquals(1, json.decodeFromString<LastFmTopTracksResponse>(singleTopTrack).toptracks.track.size)

        val singleTopArtist =
            """{"topartists":{"artist":{"name":"Artist","playcount":"99","@attr":{"rank":"1"}}}}"""
        assertEquals(1, json.decodeFromString<LastFmTopArtistsResponse>(singleTopArtist).topartists.artist.size)
    }

    @Test
    fun `estimated play time falls back to 3 minutes when duration missing`() {
        assertEquals(215_000L, EventDeduplicator.estimatedPlayTimeMs(215))
        assertEquals(EventDeduplicator.DEFAULT_ESTIMATED_PLAY_TIME_MS, EventDeduplicator.estimatedPlayTimeMs(0))
        assertEquals(EventDeduplicator.DEFAULT_ESTIMATED_PLAY_TIME_MS, EventDeduplicator.estimatedPlayTimeMs(-1))
        assertEquals(EventDeduplicator.DEFAULT_ESTIMATED_PLAY_TIME_MS, EventDeduplicator.estimatedPlayTimeMs(null))
    }
}
