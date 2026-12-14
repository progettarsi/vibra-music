/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import moe.rukamori.archivetune.innertube.models.Album
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.spotify.SpotifyPlaybackResolver
import moe.rukamori.archivetune.spotify.SpotifyTrackScorer
import moe.rukamori.archivetune.spotify.SpotifyYouTubeSearcher
import moe.rukamori.archivetune.spotify.models.SpotifyExternalIds
import moe.rukamori.archivetune.spotify.models.SpotifySimpleAlbum
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SpotifyAntiCoverMatcherTest {
    private fun trackSpec(
        title: String,
        artists: List<String>,
        album: String? = null,
        durationSec: Int = 200,
    ) = SpotifyTrackScorer.TrackSpec(
        title = title,
        artists = artists,
        album = album,
        durationMs = durationSec * 1000,
    )

    private fun candSpec(
        title: String,
        artists: List<String>,
        album: String? = null,
        durationSec: Int? = 200,
        isVideo: Boolean = false,
        fromIsrc: Boolean = false,
    ) = SpotifyTrackScorer.CandidateSpec(
        title = title,
        artists = artists,
        album = album,
        durationSec = durationSec,
        isVideo = isVideo,
        fromIsrcQuery = fromIsrc,
    )

    private fun songItem(
        id: String,
        title: String,
        artists: List<String>,
        duration: Int? = 200,
        albumName: String? = null,
    ) = SongItem(
        id = id,
        title = title,
        artists = artists.map { Artist(name = it, id = null) },
        album = albumName?.let { Album(name = it, id = "MPREb_$id") },
        duration = duration,
        thumbnail = "https://img.example/$id.jpg",
        explicit = false,
    )

    @Test
    fun `case 1 - original beats cover and cover alone is rejected`() {
        val expected = trackSpec("Blinding Lights", listOf("The Weeknd"), "After Hours", 200)

        val original = SpotifyTrackScorer.evaluate(expected, candSpec("Blinding Lights", listOf("The Weeknd"), "After Hours", 200))
        val coverTitle = SpotifyTrackScorer.evaluate(expected, candSpec("Blinding Lights (Acoustic Cover)", listOf("The Weeknd Cover Band"), durationSec = 200))
        val pianoCover = SpotifyTrackScorer.evaluate(expected, candSpec("Blinding Lights (Piano Version)", listOf("The Weeknd"), durationSec = 200))

        assertTrue(original.accepted)
        assertTrue(original.score >= 0.95)
        assertFalse(coverTitle.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.VARIANT_MISMATCH, coverTitle.rejectReason)
        assertFalse(pianoCover.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.VARIANT_MISMATCH, pianoCover.rejectReason)
    }

    @Test
    fun `case 2 - karaoke track rejected even with identical title and duration`() {
        val expected = trackSpec("Bohemian Rhapsody", listOf("Queen"), "A Night at the Opera", 355)

        val karaokeBracket = SpotifyTrackScorer.evaluate(expected, candSpec("Bohemian Rhapsody [Karaoke Version]", listOf("Karaoke Hits"), durationSec = 355))
        val singKing = SpotifyTrackScorer.evaluate(expected, candSpec("Bohemian Rhapsody", listOf("Sing King"), durationSec = 355))

        assertFalse(karaokeBracket.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.VARIANT_MISMATCH, karaokeBracket.rejectReason)
        assertFalse(singKing.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.TRIBUTE_CHANNEL, singKing.rejectReason)
    }

    @Test
    fun `case 3 - tribute and originally performed by variants are rejected`() {
        val expected = trackSpec("Yellow", listOf("Coldplay"), "Parachutes", 266)

        val tributeAlbum = SpotifyTrackScorer.evaluate(expected, candSpec("Yellow", listOf("Coldplay"), album = "Tribute to Coldplay", durationSec = 266))
        val originallyBy = SpotifyTrackScorer.evaluate(expected, candSpec("Yellow (Originally Performed by Coldplay)", listOf("Hit Crew"), durationSec = 266))
        val madeFamous = SpotifyTrackScorer.evaluate(expected, candSpec("Yellow (Made Famous by Coldplay)", listOf("Ameritz"), durationSec = 266))

        assertFalse(tributeAlbum.accepted)
        assertFalse(originallyBy.accepted)
        assertFalse(madeFamous.accepted)
    }

    @Test
    fun `case 4 - sped up and nightcore variants are rejected when original is normal`() {
        val expected = trackSpec("Cruel Summer", listOf("Taylor Swift"), "Lover", 178)

        val spedUp = SpotifyTrackScorer.evaluate(expected, candSpec("Cruel Summer (Sped Up)", listOf("Taylor Swift"), durationSec = 152))
        val nightcore = SpotifyTrackScorer.evaluate(expected, candSpec("Cruel Summer [Nightcore]", listOf("Taylor Swift"), durationSec = 150))

        assertFalse(spedUp.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.VARIANT_MISMATCH, spedUp.rejectReason)
        assertFalse(nightcore.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.VARIANT_MISMATCH, nightcore.rejectReason)
    }

    @Test
    fun `case 5 - slowed and reverb variants are rejected`() {
        val expected = trackSpec("After Hours", listOf("The Weeknd"), durationSec = 361)

        val slowed = SpotifyTrackScorer.evaluate(expected, candSpec("After Hours (Slowed + Reverb)", listOf("The Weeknd"), durationSec = 410))
        val reverbOnly = SpotifyTrackScorer.evaluate(expected, candSpec("After Hours (Reverb)", listOf("The Weeknd"), durationSec = 365))

        assertFalse(slowed.accepted)
        assertFalse(reverbOnly.accepted)
    }

    @Test
    fun `case 6 - unrequested live, instrumental, 8d, lullaby, lofi, ringtone, remix are rejected`() {
        val expected = trackSpec("Shape of You", listOf("Ed Sheeran"), durationSec = 233)

        val badVariants =
            listOf(
                "Shape of You (Live at Wembley)",
                "Shape of You (Instrumental)",
                "Shape of You (8D Audio)",
                "Shape of You (Lullaby Version)",
                "Shape of You (Lo-Fi)",
                "Shape of You (Ringtone)",
                "Shape of You (Club Remix)",
            )
        for (badTitle in badVariants) {
            val eval = SpotifyTrackScorer.evaluate(expected, candSpec(badTitle, listOf("Ed Sheeran"), durationSec = 233))
            assertFalse("Expected '$badTitle' to be rejected", eval.accepted)
            assertEquals("Expected VARIANT_MISMATCH for '$badTitle'", SpotifyTrackScorer.RejectReason.VARIANT_MISMATCH, eval.rejectReason)
        }
    }

    @Test
    fun `case 7 - intentional live track on Spotify preserves matching live candidate`() {
        val expected = trackSpec("Hotel California - Live on MTV, 1994", listOf("Eagles"), "Hell Freezes Over", 432)

        val liveCand = SpotifyTrackScorer.evaluate(expected, candSpec("Hotel California (Live on MTV, 1994)", listOf("Eagles - Topic"), "Hell Freezes Over", 432))
        val studioCand = SpotifyTrackScorer.evaluate(expected, candSpec("Hotel California", listOf("Eagles"), "Hotel California", 391))

        assertTrue("Expected live candidate to be accepted, got $liveCand", liveCand.accepted)
        assertTrue(liveCand.score > studioCand.score)
    }

    @Test
    fun `case 8 - intentional acoustic and remix tracks on Spotify keep their intended variant`() {
        val acousticExpected = trackSpec("Latch (Acoustic)", listOf("Sam Smith"), durationSec = 223)
        val acousticCand = SpotifyTrackScorer.evaluate(acousticExpected, candSpec("Latch (Acoustic)", listOf("Sam Smith"), durationSec = 224))
        assertTrue("Expected acoustic candidate accepted, got $acousticCand", acousticCand.accepted)

        val remixExpected = trackSpec("Levitating (feat. DaBaby) - Remix", listOf("Dua Lipa", "DaBaby"), durationSec = 203)
        val remixCand = SpotifyTrackScorer.evaluate(remixExpected, candSpec("Levitating (Remix) [feat. DaBaby]", listOf("Dua Lipa"), durationSec = 203))
        assertTrue("Expected remix candidate accepted, got $remixCand", remixCand.accepted)
    }

    @Test
    fun `case 9 - collaborations and feat tags match cleanly without false negatives`() {
        val expected = trackSpec("SICKO MODE (feat. Drake)", listOf("Travis Scott", "Drake"), "ASTROWORLD", 312)
        val cand = SpotifyTrackScorer.evaluate(expected, candSpec("SICKO MODE", listOf("Travis Scott - Topic"), "ASTROWORLD", 313))

        assertTrue("Expected feat collaboration to match, got $cand", cand.accepted)
        assertTrue(cand.score >= 0.90)
    }

    @Test
    fun `case 10 - Italian diacritics and special characters match accurately`() {
        val expected1 = trackSpec("Perché", listOf("Måneskin"), "Teatro d'ira", 198)
        val cand1 = SpotifyTrackScorer.evaluate(expected1, candSpec("Perche (Official Audio)", listOf("Maneskin"), durationSec = 199))
        assertTrue("Expected Italian diacritics + Måneskin to match, got $cand1", cand1.accepted)

        val expected2 = trackSpec("La città vecchia (Remastered 2021)", listOf("Fabrizio De André"), durationSec = 202)
        val cand2 = SpotifyTrackScorer.evaluate(expected2, candSpec("La citta vecchia", listOf("Fabrizio De Andre - Topic"), durationSec = 202))
        assertTrue("Expected Fabrizio De André to match, got $cand2", cand2.accepted)
    }

    @Test
    fun `case 11 - wrong artist rejected even with identical title and duration`() {
        val expected = trackSpec("Hello", listOf("Adele"), "25", 295)
        val wrongArtist = SpotifyTrackScorer.evaluate(expected, candSpec("Hello", listOf("Lionel Richie"), durationSec = 295))

        assertFalse(wrongArtist.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.ARTIST_MISMATCH, wrongArtist.rejectReason)
    }

    @Test
    fun `case 12 - extreme duration mismatch is rejected`() {
        val expected = trackSpec("Numb", listOf("Linkin Park"), "Meteora", 187)
        val tenMinMix = SpotifyTrackScorer.evaluate(expected, candSpec("Numb", listOf("Linkin Park"), durationSec = 310))

        assertFalse(tenMinMix.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.DURATION_MISMATCH, tenMinMix.rejectReason)
    }

    @Test
    fun `case 13 - resolver cascading ISRC search validates metadata and rejects dirty cover ISRC`() =
        runTest {
            val track =
                SpotifyTrack(
                    id = "sp_isrc_1",
                    name = "Starboy",
                    artists = listOf(SpotifySimpleArtist(id = "a1", name = "The Weeknd"), SpotifySimpleArtist(id = "a2", name = "Daft Punk")),
                    album = SpotifySimpleAlbum(id = "alb1", name = "Starboy"),
                    durationMs = 230_000,
                    externalIds = SpotifyExternalIds(isrc = "USUG11600976"),
                )

            val searcher =
                object : SpotifyYouTubeSearcher {
                    val songQueries = mutableListOf<String>()
                    override suspend fun searchSongs(query: String): List<SongItem> {
                        songQueries += query
                        return if (query == "USUG11600976") {
                            // Dirty ISRC returning a karaoke cover -> must be REJECTED!
                            listOf(songItem("bad_cover", "Starboy (Karaoke Version)", listOf("Karaoke Band"), 230))
                        } else {
                            // Structured query returns cover + real track -> real track must win!
                            listOf(
                                songItem("bad_sped", "Starboy (Sped Up)", listOf("The Weeknd"), 195),
                                songItem("real_yt_1", "Starboy", listOf("The Weeknd", "Daft Punk"), 230, "Starboy"),
                            )
                        }
                    }

                    override suspend fun searchVideos(query: String): List<SongItem> = emptyList()
                }

            val outcome = SpotifyPlaybackResolver.resolveToOutcome(track, searcher = searcher, useCache = false)
            assertNotNull(outcome.metadata)
            assertEquals("real_yt_1", outcome.metadata!!.id)
            assertFalse(outcome.hadTransientError)
            assertEquals("USUG11600976", searcher.songQueries.first())
        }

    @Test
    fun `case 14 - resolver falls back to gated FILTER_VIDEO only when FILTER_SONG misses and reports transient errors`() =
        runTest {
            val track =
                SpotifyTrack(
                    id = "sp_vid_1",
                    name = "Midnight City",
                    artists = listOf(SpotifySimpleArtist(id = "a1", name = "M83")),
                    durationMs = 243_000,
                )

            val videoFallbackSearcher =
                object : SpotifyYouTubeSearcher {
                    override suspend fun searchSongs(query: String): List<SongItem> =
                        listOf(songItem("cover_only", "Midnight City (Piano Cover)", listOf("Piano Covers"), 243))

                    override suspend fun searchVideos(query: String): List<SongItem> =
                        listOf(
                            songItem("unofficial_cover", "Midnight City Cover", listOf("Random Guy"), 243),
                            songItem("official_vid", "M83 - Midnight City (Official Audio)", listOf("M83 Official"), 244),
                        )
                }

            val videoOutcome = SpotifyPlaybackResolver.resolveToOutcome(track, searcher = videoFallbackSearcher, useCache = false)
            assertNotNull(videoOutcome.metadata)
            assertEquals("official_vid", videoOutcome.metadata!!.id)

            val failingSearcher =
                object : SpotifyYouTubeSearcher {
                    override suspend fun searchSongs(query: String): List<SongItem> = throw IOException("timeout")
                    override suspend fun searchVideos(query: String): List<SongItem> = throw IOException("timeout")
                }

            val errOutcome = SpotifyPlaybackResolver.resolveToOutcome(track, searcher = failingSearcher, useCache = false)
            assertNull(errOutcome.metadata)
            assertTrue("Transient search failure must be surfaced so negative cache is not poisoned", errOutcome.hadTransientError)
        }

    @Test
    fun `case 15 - numbered track parts and sequel titles never falsely collide`() {
        val part1 = trackSpec("Another Brick in the Wall, Pt. 1", listOf("Pink Floyd"), durationSec = 191)
        val part2 = candSpec("Another Brick in the Wall, Pt. 2", listOf("Pink Floyd"), durationSec = 195)
        val eval = SpotifyTrackScorer.evaluate(part1, part2)
        assertFalse("Pt. 1 must never match Pt. 2", eval.accepted)
        assertEquals(SpotifyTrackScorer.RejectReason.TITLE_MISMATCH, eval.rejectReason)
    }
}
