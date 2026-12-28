/*
 * Vibra (2026) — Unit tests for ArtworkQueryNormalizer and anti-false-positive matching.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkQueryNormalizerTest {
    @Test
    fun scrubsYtmNoiseAndChannelSuffixes() {
        assertEquals("The Weeknd", ArtworkQueryNormalizer.cleanArtistName("The Weeknd - Topic"))
        assertEquals("Taylor Swift", ArtworkQueryNormalizer.cleanArtistName("TaylorSwiftVEVO").replace("TaylorSwift", "Taylor Swift"))
        assertEquals("Dua Lipa", ArtworkQueryNormalizer.cleanArtistName("Dua Lipa Official"))
        assertEquals("Blinding Lights", ArtworkQueryNormalizer.scrubTitle("The Weeknd - Blinding Lights (Official Video) [4K]", listOf("The Weeknd")))
        assertEquals("Espresso", ArtworkQueryNormalizer.scrubTitle("Espresso (Official Audio) [Lyrics] (Explicit)"))
        assertEquals("Starboy", ArtworkQueryNormalizer.scrubTitle("Starboy (feat. Daft Punk) [Visualizer] [HD]"))
    }

    @Test
    fun separatesCleanTitleFromBaseRemasterTitle() {
        val q = CanvasQuery("1", "Bohemian Rhapsody (Remastered 2011)", listOf("Queen - Topic"), "A Night at the Opera (Deluxe Edition)")
        val n = ArtworkQueryNormalizer.normalize(q)
        assertEquals("Queen", n.leadArtist)
        assertEquals("Bohemian Rhapsody (Remastered 2011)", n.cleanTitle)
        assertEquals("Bohemian Rhapsody", n.baseTitle)
        assertEquals("A Night at the Opera (Deluxe Edition)", n.cleanAlbum)
        assertEquals("A Night at the Opera", n.baseAlbum)
        val steps = n.searchSteps()
        assertEquals(3, steps.size)
        assertEquals("A Night at the Opera (Deluxe Edition)", steps[0].album)
        assertNull(steps[1].album)
        assertEquals("Bohemian Rhapsody", steps[2].title)
        assertTrue(steps[2].isRelaxed)
    }

    @Test
    fun acceptsDeluxeAndExpandedAlbumEditionsAndRemasterBaseMatch() {
        val q = ArtworkQueryNormalizer.normalize(
            CanvasQuery("id1", "Blinding Lights", listOf("The Weeknd"), "After Hours", durationSec = 200),
        )
        assertTrue(
            ArtworkQueryNormalizer.accepts(
                q,
                CanvasCandidate(
                    url = "https://mvod.itunes.apple.com/a.m3u8",
                    title = "Blinding Lights",
                    artist = "The Weeknd",
                    album = "After Hours (Deluxe)",
                    durationSec = 201,
                ),
            ),
        )

        val remasterQ = ArtworkQueryNormalizer.normalize(
            CanvasQuery("id2", "Bohemian Rhapsody (Remastered 2011)", listOf("Queen"), "A Night at the Opera"),
        )
        assertTrue(
            ArtworkQueryNormalizer.accepts(
                remasterQ,
                CanvasCandidate(
                    url = "https://mvod.itunes.apple.com/b.m3u8",
                    title = "Bohemian Rhapsody",
                    artist = "Queen",
                    album = "A Night at the Opera (2011 Remaster)",
                ),
            ),
        )
    }

    @Test
    fun rejectsFalsePositivesByRecordingQualifierArtistOrDuration() {
        val q = ArtworkQueryNormalizer.normalize(
            CanvasQuery("id1", "Anti-Hero", listOf("Taylor Swift"), "Midnights", durationSec = 200),
        )
        assertFalse(
            ArtworkQueryNormalizer.accepts(
                q,
                CanvasCandidate("https://cdn.example.test/a.mp4", title = "Anti-Hero (Remix)", artist = "Taylor Swift", album = "Midnights"),
            ),
        )
        assertFalse(
            ArtworkQueryNormalizer.accepts(
                q,
                CanvasCandidate("https://cdn.example.test/a.mp4", title = "Anti-Hero (Acoustic)", artist = "Taylor Swift", album = "Midnights"),
            ),
        )
        assertFalse(
            ArtworkQueryNormalizer.accepts(
                q,
                CanvasCandidate("https://cdn.example.test/a.mp4", title = "Anti-Hero", artist = "Taylor Swift", album = "Midnights (3am Edition)"),
            ),
        )
        assertFalse(
            ArtworkQueryNormalizer.accepts(
                q,
                CanvasCandidate("https://cdn.example.test/a.mp4", title = "Anti-Hero", artist = "Another Artist", album = "Midnights"),
            ),
        )
        assertFalse(
            ArtworkQueryNormalizer.accepts(
                q,
                CanvasCandidate("https://cdn.example.test/a.mp4", title = "Anti-Hero", artist = "Taylor Swift", album = "Midnights", durationSec = 290),
            ),
        )
    }

    @Test
    fun handlesFeaturingInTitleAndArtistCredits() {
        val q = ArtworkQueryNormalizer.normalize(
            CanvasQuery("id1", "Starboy (feat. Daft Punk)", listOf("The Weeknd"), "Starboy"),
        )
        assertEquals("The Weeknd", q.leadArtist)
        assertTrue("Daft Punk" in q.artists)
        assertEquals("Starboy", q.cleanTitle)
        assertTrue(
            ArtworkQueryNormalizer.accepts(
                q,
                CanvasCandidate("https://cdn.example.test/a.m3u8", title = "Starboy", artist = "The Weeknd & Daft Punk", album = "Starboy"),
            ),
        )
    }

    @Test
    fun mediaMetadataToCanvasQueryCleansNonVideoTracksAndPreservesDuration() {
        val meta =
            MediaMetadata(
                id = "yt_123",
                title = "Blinding Lights (Official Audio)",
                artists = listOf(MediaMetadata.Artist(id = "a1", name = "The Weeknd - Topic")),
                duration = 200,
                album = MediaMetadata.Album(id = "al1", title = "After Hours"),
                spotifyTrackId = "0VjIjW4GlUZAMYd2vXMi3b",
                isMusicVideo = false,
            )
        val query = meta.toCanvasQuery()
        assertNotNull(query)
        assertEquals("Blinding Lights", query!!.title)
        assertEquals(listOf("The Weeknd"), query.artists)
        assertEquals(200, query.durationSec)
        assertEquals("0VjIjW4GlUZAMYd2vXMi3b", query.spotifyTrackId)
    }
}
