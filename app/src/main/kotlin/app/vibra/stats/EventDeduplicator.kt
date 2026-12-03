/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.stats

import app.vibra.stats.db.EventDedupeRow
import app.vibra.stats.db.EventSource
import moe.rukamori.archivetune.spotify.SpotifyMapper
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * Wall-clock representation matching ArchiveTune/Vibra's `event.timestamp` convention:
 * `MusicService` inserts `LocalDateTime.now()` and `Converters` serializes it via `ZoneOffset.UTC`.
 * Converting external UTC instants (Last.fm `uts`, Spotify `played_at`) to the listener's local
 * wall clock ensures exact ±5 min cross-source deduplication and accurate hourly/daily stats.
 */
data class WallClockEventTime(
    val localDateTime: LocalDateTime,
    val storedTimestampMs: Long,
    val dayStartMs: Long,
    val dayEndMs: Long,
)

/**
 * Pure, testable deduplication & matching rules for multi-source listening history imports.
 *
 * Hierarchy of timestamp precision:
 *   LOCAL (4) > LASTFM (3) > SPOTIFY_RECENT (2) > YTM_HISTORY (1)
 */
object EventDeduplicator {
    /** Two exact-timestamp plays of the same song within ±5 minutes are treated as the same listen. */
    const val EXACT_DEDUPE_WINDOW_MS: Long = 5 * 60 * 1_000L

    /** Default estimated play time (3 min) when an external source has no duration metadata. */
    const val DEFAULT_ESTIMATED_PLAY_TIME_MS: Long = 180_000L

    /** Converts a true UTC [Instant] into the DB's wall-clock `LocalDateTime` and stored millis. */
    fun instantToWallClock(
        instant: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
    ): WallClockEventTime {
        val local = LocalDateTime.ofInstant(instant, zone)
        val storedMs = local.toInstant(ZoneOffset.UTC).toEpochMilli()
        val day = local.toLocalDate()
        val dayStartMs = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val dayEndMs = day.atTime(23, 59, 59, 999_000_000).toInstant(ZoneOffset.UTC).toEpochMilli()
        return WallClockEventTime(
            localDateTime = local,
            storedTimestampMs = storedMs,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
        )
    }

    /**
     * Decides whether a candidate exact-timestamp event ([EventSource.LASTFM] or
     * [EventSource.SPOTIFY_RECENT]) should be inserted given existing events in
     * `[timestampMs - EXACT_DEDUPE_WINDOW_MS, timestampMs + EXACT_DEDUPE_WINDOW_MS]`.
     */
    fun shouldInsertExactEvent(
        source: String,
        externalKey: String,
        timestampMs: Long,
        nearbyExisting: List<EventDedupeRow>,
    ): Boolean {
        if (nearbyExisting.any { it.source == source && it.externalKey == externalKey }) {
            return false
        }
        val candidateRank = EventSource.precisionRank(source)
        return nearbyExisting.none { existing ->
            val withinWindow = abs(existing.timestamp - timestampMs) <= EXACT_DEDUPE_WINDOW_MS
            withinWindow && EventSource.precisionRank(existing.source) >= candidateRank
        }
    }

    /**
     * Computes how many new [EventSource.YTM_HISTORY] events to insert for a song inside a coarse
     * [HistoryTimeBucket], given:
     * - [ytmOccurrencesInBucket]: how many times the song appeared in this YTM history bucket
     * - [existingHighPrecisionCount]: count of LOCAL / LASTFM / SPOTIFY_RECENT events already
     *   recorded for this song inside the same bucket
     * - [existingYtmCount]: count of YTM_HISTORY events already imported for this song inside this bucket
     *
     * Always returns >= 0. Re-running the sync with unchanged data yields 0 (100% idempotent).
     */
    fun ytmExcessCountToInsert(
        ytmOccurrencesInBucket: Int,
        existingHighPrecisionCount: Int,
        existingYtmCount: Int,
    ): Int {
        val alreadyCovered = existingHighPrecisionCount + existingYtmCount
        return (ytmOccurrencesInBucket - alreadyCovered).coerceAtLeast(0)
    }

    /**
     * Scores a YouTube Music search candidate against an external (Last.fm / Spotify) track while
     * checking every artist listed on the candidate as well as the joined artist string, so multi-artist
     * and featuring collaborations match accurately even when duration metadata is absent (Last.fm).
     */
    fun bestExternalTrackMatchScore(
        targetTitle: String,
        targetArtist: String,
        targetDurationMs: Int,
        candidateTitle: String,
        candidateArtists: List<String>,
        candidateDurationSec: Int?,
    ): Double {
        val precomputed = SpotifyMapper.precompute(targetTitle, targetArtist, targetDurationMs)
        val artistVariants =
            buildList {
                candidateArtists.filter { it.isNotBlank() }.forEach(::add)
                if (candidateArtists.size > 1) {
                    add(candidateArtists.filter { it.isNotBlank() }.joinToString(", "))
                }
                if (isEmpty()) add("")
            }
        return artistVariants.maxOf { candArtist ->
            SpotifyMapper.matchScorePrecomputed(
                precomputed = precomputed,
                candidateTitle = candidateTitle,
                candidateArtist = candArtist,
                candidateDurationSec = candidateDurationSec,
            )
        }
    }

    /** Estimates playTimeMs for an imported external play from the resolved song duration (seconds). */
    fun estimatedPlayTimeMs(durationSeconds: Int?): Long {
        val sec = durationSeconds ?: 0
        return if (sec > 0) sec.toLong() * 1_000L else DEFAULT_ESTIMATED_PLAY_TIME_MS
    }
}
