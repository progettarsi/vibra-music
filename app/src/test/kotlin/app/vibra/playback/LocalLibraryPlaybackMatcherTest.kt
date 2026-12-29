/*
 * Vibra (2026) — unit tests for quality-prioritized local library matching and overrides.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibraryPlaybackMatcherTest {
    private fun localSong(
        id: String,
        title: String,
        artist: String,
        durationSec: Int = 210,
        mimeType: String = "audio/mpeg",
        codecs: String = "",
        bitrate: Int = 0,
        sampleRate: Int? = null,
        sizeBytes: Long = 0L,
    ): Song =
        Song(
            song =
                SongEntity(
                    id = id,
                    title = title,
                    duration = durationSec,
                    isLocal = true,
                ),
            artists = listOf(ArtistEntity(id = "local_artist_$artist", name = artist, isLocal = true)),
            album = null,
            format =
                FormatEntity(
                    id = id,
                    itag = -1,
                    mimeType = mimeType,
                    codecs = codecs,
                    bitrate = bitrate,
                    sampleRate = sampleRate,
                    contentLength = sizeBytes,
                    loudnessDb = null,
                    playbackUrl = null,
                ),
        )

    @Test
    fun `auto match prioritizes hi-res lossless over cd lossless over high bitrate mp3`() {
        val mp3Low = localSong("content://media/1", "Nude", "Radiohead", mimeType = "audio/mpeg", bitrate = 128_000)
        val mp3High = localSong("content://media/2", "Nude", "Radiohead", mimeType = "audio/mpeg", bitrate = 320_000)
        val flacCd = localSong("content://media/3", "Nude", "Radiohead", mimeType = "audio/flac", sampleRate = 44_100, sizeBytes = 25_000_000L)
        val flacHiRes = localSong("content://media/4", "Nude", "Radiohead", mimeType = "audio/flac", sampleRate = 96_000, sizeBytes = 70_000_000L)

        val match =
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = "dQw4w9WgXcQ",
                title = "Nude",
                artists = listOf("Radiohead"),
                durationSeconds = 212,
                localSongs = listOf(mp3Low, mp3High, flacCd, flacHiRes),
                autoMatchEnabled = true,
                override = null,
            )

        assertNotNull(match)
        assertEquals("content://media/4", match!!.localSong.id)
        assertFalse(match.isManual)
        assertTrue(match.qualityRank.isHiRes)
        assertTrue(match.qualityRank.isLossless)
    }

    @Test
    fun `auto match accepts any local format when lossless is absent and prefers higher bitrate`() {
        val mp3Low = localSong("content://media/10", "Time", "Pink Floyd", durationSec = 413, mimeType = "audio/mpeg", sizeBytes = 6_600_000L)
        val mp3High = localSong("content://media/11", "Time", "Pink Floyd", durationSec = 413, mimeType = "audio/mpeg", sizeBytes = 16_500_000L)

        val match =
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = "yt_time_123",
                title = "Time",
                artists = listOf("Pink Floyd"),
                durationSeconds = 414,
                localSongs = listOf(mp3Low, mp3High),
                autoMatchEnabled = true,
                override = null,
            )

        assertNotNull(match)
        assertEquals("content://media/11", match!!.localSong.id)
    }

    @Test
    fun `auto match rejects duration mismatch and wrong artist`() {
        val wrongDuration = localSong("content://media/20", "Paranoid Android", "Radiohead", durationSec = 450, mimeType = "audio/flac")
        val wrongArtist = localSong("content://media/21", "Paranoid Android", "Completely Different Band", durationSec = 383, mimeType = "audio/flac")

        val match =
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = "yt_pa",
                title = "Paranoid Android",
                artists = listOf("Radiohead"),
                durationSeconds = 383,
                localSongs = listOf(wrongDuration, wrongArtist),
                autoMatchEnabled = true,
                override = null,
            )

        assertNull(match)
    }

    @Test
    fun `manual override wins over higher quality auto match and works when auto match is disabled`() {
        val mp3Manual = localSong("content://media/30", "Reckoner (Alt)", "Radiohead", mimeType = "audio/mpeg", bitrate = 192_000)
        val flacAuto = localSong("content://media/31", "Reckoner", "Radiohead", mimeType = "audio/flac", sampleRate = 96_000)

        val match =
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = "yt_reckoner",
                title = "Reckoner",
                artists = listOf("Radiohead"),
                durationSeconds = 210,
                localSongs = listOf(mp3Manual, flacAuto),
                autoMatchEnabled = false,
                override = LocalPlaybackOverride.UseLocal("content://media/30"),
            )

        assertNotNull(match)
        assertEquals("content://media/30", match!!.localSong.id)
        assertTrue(match.isManual)
    }

    @Test
    fun `force remote override disables local auto matching`() {
        val flac = localSong("content://media/40", "Weird Fishes", "Radiohead", mimeType = "audio/flac")

        val match =
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = "yt_wf",
                title = "Weird Fishes",
                artists = listOf("Radiohead"),
                durationSeconds = 210,
                localSongs = listOf(flac),
                autoMatchEnabled = true,
                override = LocalPlaybackOverride.ForceRemote,
            )

        assertNull(match)
    }

    @Test
    fun `already local media id never re-matches and missing manual target returns null`() {
        val flac = localSong("content://media/50", "All I Need", "Radiohead", mimeType = "audio/flac")

        assertNull(
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = "content://media/50",
                title = "All I Need",
                artists = listOf("Radiohead"),
                durationSeconds = 210,
                localSongs = listOf(flac),
                autoMatchEnabled = true,
                override = null,
            ),
        )
        assertNull(
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = "yt_missing",
                title = "All I Need",
                artists = listOf("Radiohead"),
                durationSeconds = 210,
                localSongs = listOf(flac),
                autoMatchEnabled = true,
                override = LocalPlaybackOverride.UseLocal("content://media/deleted"),
            ),
        )
    }

    @Test
    fun `picker ranking puts matching lossless track ahead of matching lossy and unrelated tracks`() {
        val unrelatedFlac = localSong("content://media/60", "Unrelated Song", "Other Artist", mimeType = "audio/flac")
        val matchingMp3 = localSong("content://media/61", "Jigsaw Falling Into Place", "Radiohead", mimeType = "audio/mpeg", bitrate = 320_000)
        val matchingFlac = localSong("content://media/62", "Jigsaw Falling Into Place", "Radiohead", mimeType = "audio/flac", sampleRate = 44_100)

        val ranked =
            LocalLibraryPlaybackMatcher.rankLocalCandidatesForPicker(
                query = "",
                targetTitle = "Jigsaw Falling Into Place",
                targetArtists = listOf("Radiohead"),
                localSongs = listOf(unrelatedFlac, matchingMp3, matchingFlac),
            )

        assertEquals(3, ranked.size)
        assertEquals("content://media/62", ranked[0].first.id)
        assertEquals("content://media/61", ranked[1].first.id)
        assertEquals("content://media/60", ranked[2].first.id)
    }
}
