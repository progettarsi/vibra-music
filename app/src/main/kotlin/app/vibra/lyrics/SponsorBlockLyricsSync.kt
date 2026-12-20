/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics

import androidx.compose.runtime.Immutable
import moe.rukamori.archivetune.sponsorblock.SponsorBlockSegment
import kotlin.math.max

/**
 * Bidirectional mapping between the raw video/player timeline and the playable musical timeline
 * when SponsorBlock skips non-music sections (intros, skits, silences, sponsors, outros).
 *
 * External lyrics providers (BetterLyrics, LRCLIB, Apple Music, Spotify, Musixmatch, KuGou, etc.)
 * align timestamps to the studio audio track (`0ms` = start of music), whereas YouTube music videos
 * include non-music padding that SponsorBlock skips via `player.seekTo(...)`.
 *
 * All hot-path queries operate on primitive [LongArray]s with zero per-frame allocations.
 */
@Immutable
class SponsorBlockLyricsTimeline private constructor(
    private val starts: LongArray,
    private val ends: LongArray,
    val totalSkippedMs: Long,
) {
    val isEmpty: Boolean
        get() = starts.isEmpty()

    /**
     * Maps a raw [playerPositionMs] (video timeline) to the effective musical/lyrics position by
     * subtracting all skipped non-music durations preceding or covering [playerPositionMs].
     * While [playerPositionMs] is inside a skipped segment, the mapped position holds steadily at
     * the segment's seam rather than jumping or drifting ahead.
     */
    fun toLyricsPositionMs(playerPositionMs: Long): Long {
        val pos = playerPositionMs.coerceAtLeast(0L)
        if (isEmpty) return pos
        var skippedBefore = 0L
        for (i in starts.indices) {
            val start = starts[i]
            if (pos <= start) break
            val end = ends[i]
            if (pos >= end) {
                skippedBefore += end - start
            } else {
                skippedBefore += pos - start
                break
            }
        }
        return (pos - skippedBefore).coerceAtLeast(0L)
    }

    /**
     * Inverse of [toLyricsPositionMs]: maps a [lyricsPositionMs] (musical timeline, e.g. when the
     * user taps a lyric line to seek) back to the video/player timeline so seeking lands on the
     * actual sung moment and never inside a skipped SponsorBlock segment.
     */
    fun toPlayerPositionMs(
        lyricsPositionMs: Long,
        maxDurationMs: Long = Long.MAX_VALUE,
    ): Long {
        val target = lyricsPositionMs.coerceAtLeast(0L)
        val ceiling = maxDurationMs.coerceAtLeast(0L)
        if (isEmpty) return target.coerceAtMost(ceiling)
        var playerPos = target
        for (i in starts.indices) {
            val start = starts[i]
            if (start <= playerPos) {
                playerPos += ends[i] - start
            } else {
                break
            }
        }
        return playerPos.coerceAtMost(ceiling)
    }

    /** Returns `true` while [playerPositionMs] lies inside `[startMs, endMs)` of a skipped segment. */
    fun isInsideSkippedSegment(playerPositionMs: Long): Boolean {
        if (isEmpty || playerPositionMs < 0L) return false
        for (i in starts.indices) {
            val start = starts[i]
            if (playerPositionMs < start) return false
            if (playerPositionMs < ends[i]) return true
        }
        return false
    }

    /** Total skipped milliseconds clipped to `[0, durationMs]`. */
    fun totalSkippedWithin(durationMs: Long): Long {
        if (isEmpty || durationMs <= 0L) return 0L
        var skipped = 0L
        for (i in starts.indices) {
            val start = starts[i]
            if (start >= durationMs) break
            val end = minOf(ends[i], durationMs)
            if (end > start) skipped += end - start
        }
        return skipped
    }

    /** Effective playable musical duration after excluding SponsorBlock skipped segments. */
    fun toLyricsDurationMs(playerDurationMs: Long): Long {
        if (isEmpty || playerDurationMs <= 0L) return playerDurationMs
        return (playerDurationMs - totalSkippedWithin(playerDurationMs)).coerceAtLeast(0L)
    }

    /**
     * Decides whether this timeline adjustment should apply to synced lyrics whose last vocal line
     * begins at [lastVocalStartMs] on a video of length [videoDurationMs].
     *
     * Protects video-aligned captions (such as YouTube Subtitles) whose timestamps already span
     * the un-skipped video timeline and therefore exceed the playable musical duration.
     */
    fun shouldApplyToLyrics(
        videoDurationMs: Long,
        lastVocalStartMs: Long,
    ): Boolean {
        if (isEmpty) return false
        if (videoDurationMs <= 0L || lastVocalStartMs <= 0L) return true
        val playableDurationMs = toLyricsDurationMs(videoDurationMs)
        if (playableDurationMs <= 0L) return false
        return lastVocalStartMs <= playableDurationMs + VIDEO_ALIGNED_TOLERANCE_MS
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SponsorBlockLyricsTimeline) return false
        return starts.contentEquals(other.starts) && ends.contentEquals(other.ends)
    }

    override fun hashCode(): Int = 31 * starts.contentHashCode() + ends.contentHashCode()

    companion object {
        private const val VIDEO_ALIGNED_TOLERANCE_MS = 4_000L

        val Empty = SponsorBlockLyricsTimeline(LongArray(0), LongArray(0), 0L)

        fun from(segments: List<SponsorBlockSegment>): SponsorBlockLyricsTimeline {
            if (segments.isEmpty()) return Empty
            val valid =
                segments
                    .mapNotNull { seg ->
                        val start = seg.startMs.coerceAtLeast(0L)
                        val end = seg.endMs
                        if (end > start) SponsorBlockSegment(start, end) else null
                    }.sortedWith(compareBy(SponsorBlockSegment::startMs, SponsorBlockSegment::endMs))
            if (valid.isEmpty()) return Empty

            val merged = ArrayList<SponsorBlockSegment>(valid.size)
            for (seg in valid) {
                val prev = merged.lastOrNull()
                if (prev != null && seg.startMs <= prev.endMs) {
                    merged[merged.lastIndex] = prev.copy(endMs = max(prev.endMs, seg.endMs))
                } else {
                    merged += seg
                }
            }

            val starts = LongArray(merged.size)
            val ends = LongArray(merged.size)
            var total = 0L
            for (i in merged.indices) {
                val seg = merged[i]
                starts[i] = seg.startMs
                ends[i] = seg.endMs
                total += seg.endMs - seg.startMs
            }
            return SponsorBlockLyricsTimeline(starts, ends, total)
        }
    }
}
