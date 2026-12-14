/*
 * Vibra (2026) — deterministic unit tests for Dynamic Anti-Repetition Bento "For You" (Slot 0).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import app.vibra.ui.components.MediaCardKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForYouQuickAccessComposerTest {
    private fun candidate(
        id: String,
        title: String,
        kind: MediaCardKind,
        artist: String? = null,
        affinity: Double = 0.85,
        taste: Double = 0.0,
    ): ForYouCandidate {
        val canon =
            when (kind) {
                MediaCardKind.Song -> HomeLayoutComposer.canonicalSongKey(title, artist)
                MediaCardKind.Album -> HomeLayoutComposer.canonicalAlbumKey(title, artist)
                MediaCardKind.Playlist -> HomeLayoutComposer.canonicalPlaylistKey(title)
                else -> "other:$id"
            }
        return ForYouCandidate(
            card =
                HomeCardModel(
                    id = id,
                    title = title,
                    subtitle = artist,
                    kind = kind,
                    tasteScore = taste,
                    target = HomeItemTarget.LocalRoute("test/$id"),
                    canonicalKey = canon,
                ),
            baseAffinity = affinity,
            artistKey = ForYouQuickAccessComposer.extractArtistKey(artist, artist),
        )
    }

    @Test
    fun `dynamic composer produces varied non-fixed kind combinations instead of always Song + Album + Playlist`() {
        val tracker = ForYouExposureTracker()
        val now = 1_700_000_000_000L
        val pool =
            listOf(
                candidate("s1", "Midnight City", MediaCardKind.Song, "M83", affinity = 0.92),
                candidate("s2", "Instant Crush", MediaCardKind.Song, "Daft Punk", affinity = 0.90),
                candidate("s3", "Blinding Lights", MediaCardKind.Song, "The Weeknd", affinity = 0.88),
                candidate("s4", "SANGHA", MediaCardKind.Song, "MACE", affinity = 0.86),
                candidate("a1", "Random Access Memories", MediaCardKind.Album, "Daft Punk", affinity = 0.91),
                candidate("a2", "After Hours", MediaCardKind.Album, "The Weeknd", affinity = 0.89),
                candidate("a3", "Orbit Orbit", MediaCardKind.Album, "Caparezza", affinity = 0.87),
                candidate("a4", "Carattere Speciale", MediaCardKind.Album, "tha Supreme", affinity = 0.85),
                candidate("p1", "Daily Mix 1", MediaCardKind.Playlist, null, affinity = 0.90),
                candidate("p2", "Discover Weekly", MediaCardKind.Playlist, null, affinity = 0.88),
                candidate("p3", "Night Drive", MediaCardKind.Playlist, null, affinity = 0.84),
            )

        val signatures = mutableSetOf<List<MediaCardKind>>()
        repeat(8) { refreshIdx ->
            val picked =
                ForYouQuickAccessComposer.compose(
                    candidates = pool,
                    exposure = tracker.snapshot(now + refreshIdx * 60_000L),
                    nowMs = now + refreshIdx * 60_000L,
                    sessionSeed = refreshIdx.toLong() + 1L,
                )
            assertEquals(3, picked.size)
            signatures += picked.map { it.kind }
            tracker.recordSelection(picked, now + refreshIdx * 60_000L)
        }

        // Must produce genuinely varied compositions, not locked to [Song, Album, Playlist].
        assertTrue(
            "Expected >= 3 distinct 3-tile kind combinations across refreshes, got $signatures",
            signatures.size >= 3,
        )
        assertTrue(
            "Expected at least one non-fixed combination (not [Song, Album, Playlist]), got $signatures",
            signatures.any { it != listOf(MediaCardKind.Song, MediaCardKind.Album, MediaCardKind.Playlist) },
        )
    }

    @Test
    fun `consecutive refreshes rotate tiles via impression decay instead of repeating the same song and playlist`() {
        val tracker = ForYouExposureTracker(cooldownMs = 4L * 60L * 60L * 1_000L)
        val t0 = 1_700_000_000_000L
        val pool =
            listOf(
                candidate("s1", "Track 1", MediaCardKind.Song, "Artist 1", affinity = 0.95),
                candidate("s2", "Track 2", MediaCardKind.Song, "Artist 2", affinity = 0.88),
                candidate("a1", "Album 1", MediaCardKind.Album, "Artist 3", affinity = 0.94),
                candidate("a2", "Album 2", MediaCardKind.Album, "Artist 4", affinity = 0.87),
                candidate("p1", "Playlist 1", MediaCardKind.Playlist, null, affinity = 0.93),
                candidate("p2", "Playlist 2", MediaCardKind.Playlist, null, affinity = 0.86),
            )

        val first = ForYouQuickAccessComposer.compose(pool, tracker.snapshot(t0), nowMs = t0, sessionSeed = 10L)
        assertEquals(3, first.size)
        tracker.recordSelection(first, t0)

        val t1 = t0 + 30_000L
        val second = ForYouQuickAccessComposer.compose(pool, tracker.snapshot(t1), nowMs = t1, sessionSeed = 11L)
        assertEquals(3, second.size)

        val firstIds = first.map { it.id }.toSet()
        val secondIds = second.map { it.id }.toSet()
        assertNotEquals("Consecutive refresh must not pin the exact same 3 tiles", firstIds, secondIds)
        assertTrue(
            "All 3 freshly exposed unseen items should replace the 3 decayed items when 6+ candidates exist; first=$firstIds second=$secondIds",
            (firstIds intersect secondIds).isEmpty(),
        )
    }

    @Test
    fun `artist diversity prevents consecutive tiles from the same artist when alternatives exist`() {
        val pool =
            listOf(
                candidate("s1", "Song A", MediaCardKind.Song, "The Weeknd", affinity = 0.99),
                candidate("s2", "Song B", MediaCardKind.Song, "The Weeknd", affinity = 0.98),
                candidate("a1", "After Hours", MediaCardKind.Album, "The Weeknd", affinity = 0.97),
                candidate("a2", "Dawn FM", MediaCardKind.Album, "The Weeknd", affinity = 0.96),
                candidate("s3", "Track Alt 1", MediaCardKind.Song, "Daft Punk", affinity = 0.80),
                candidate("a3", "Album Alt 2", MediaCardKind.Album, "Nayt", affinity = 0.79),
            )

        val picked = ForYouQuickAccessComposer.compose(pool, ForYouExposureSnapshot.EMPTY, nowMs = 1_000L, sessionSeed = 42L)
        assertEquals(3, picked.size)
        val artists = picked.mapNotNull { ForYouQuickAccessComposer.extractArtistKey(it.subtitle) }
        assertEquals("All 3 tiles should belong to distinct artists: $artists", 3, artists.distinct().size)
    }

    @Test
    fun `filters out podcasts, artists, and negative-taste low-affinity items`() {
        val pool =
            listOf(
                candidate("art1", "Artist Only", MediaCardKind.Artist, "Artist Only", affinity = 1.0),
                candidate("pod1", "Some Podcast", MediaCardKind.Podcast, "Host", affinity = 1.0),
                candidate("bad1", "Disliked Song", MediaCardKind.Song, "Bad Artist", affinity = 0.01, taste = -0.5),
                candidate("s1", "Good Song", MediaCardKind.Song, "Artist A", affinity = 0.85),
                candidate("a1", "Good Album", MediaCardKind.Album, "Artist B", affinity = 0.84),
                candidate("p1", "Good Playlist", MediaCardKind.Playlist, null, affinity = 0.83),
            )

        val picked = ForYouQuickAccessComposer.compose(pool, ForYouExposureSnapshot.EMPTY, nowMs = 1_000L, sessionSeed = 7L)
        assertEquals(3, picked.size)
        assertFalse(picked.any { it.id in setOf("art1", "pod1", "bad1") })
    }
}
