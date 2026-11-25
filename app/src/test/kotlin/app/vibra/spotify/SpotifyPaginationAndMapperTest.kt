/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import moe.rukamori.archivetune.spotify.SpotifyHashProvider
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class SpotifyPaginationAndMapperTest {
    @Test
    fun japaneseKanaDakutenAndHandakutenArePreserved() {
        val ga = SpotifyMapper.normalizeUnicodeText("がっこう")
        val ka = SpotifyMapper.normalizeUnicodeText("かっこう")
        assertNotEquals("Dakuten must not collapse が into か", ga, ka)

        val ba = SpotifyMapper.normalizeUnicodeText("バンド")
        val pa = SpotifyMapper.normalizeUnicodeText("パンド")
        val ha = SpotifyMapper.normalizeUnicodeText("ハンド")
        assertNotEquals(ba, pa)
        assertNotEquals(ba, ha)
        assertNotEquals(pa, ha)
    }

    @Test
    fun halfwidthKatakanaNormalizesToCanonicalFullwidthKana() {
        val halfwidth = SpotifyMapper.normalizeUnicodeText("ｶﾞﾝﾀﾞﾑ")
        val fullwidth = SpotifyMapper.normalizeUnicodeText("ガンダム")
        assertEquals(fullwidth, halfwidth)
    }

    @Test
    fun europeanDiacriticsFoldCleanlyWithoutDeletingLetters() {
        assertEquals("perche", SpotifyMapper.normalizeUnicodeText("Perché"))
        assertEquals("cafe", SpotifyMapper.normalizeUnicodeText("Café"))
        assertEquals("citta", SpotifyMapper.normalizeUnicodeText("Città"))
        assertEquals("fruhling", SpotifyMapper.normalizeUnicodeText("Frühling"))
    }

    @Test
    fun nonLatinScriptsArePreservedAndDistinguished() {
        val scoreSame =
            SpotifyMapper.matchScore(
                spotifyTitle = "夜に駆ける",
                spotifyArtist = "YOASOBI",
                spotifyDurationMs = 261_000,
                candidateTitle = "夜に駆ける (Official Video)",
                candidateArtist = "YOASOBI - Topic",
                candidateDurationSec = 261,
            )
        val scoreDifferent =
            SpotifyMapper.matchScore(
                spotifyTitle = "夜に駆ける",
                spotifyArtist = "YOASOBI",
                spotifyDurationMs = 261_000,
                candidateTitle = "アイドル",
                candidateArtist = "YOASOBI",
                candidateDurationSec = 213,
            )
        assertTrue("Expected high score for same Japanese song, got $scoreSame", scoreSame >= 0.90)
        assertTrue("Expected low score for different Japanese song, got $scoreDifferent", scoreDifferent < 0.55)
    }

    @Test
    fun spotifyMapperIsThreadSafeUnderConcurrentCalls() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks =
                (0 until 200).map { i ->
                    Callable {
                        SpotifyMapper.matchScore(
                            spotifyTitle = "Song Title #$i (Remastered 2024)",
                            spotifyArtist = "Artista Perché $i",
                            spotifyDurationMs = 180_000 + i * 100,
                            candidateTitle = "Song Title #$i (Official Audio)",
                            candidateArtist = "Artista Perche $i - Topic",
                            candidateDurationSec = 180 + i / 10,
                        )
                    }
                }
            val results = pool.invokeAll(tasks).map { it.get() }
            assertTrue(results.all { it >= 0.80 })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun spotifyPagingTracksRawCountSeparatelyFromFilteredItems() {
        // Simulates a page of 50 raw Spotify items where 1 item was filtered out as a local/unavailable track.
        val page =
            SpotifyPaging(
                items = (1..49).map { "track_$it" },
                total = 200,
                limit = 50,
                offset = 0,
                rawCount = 50,
            )
        assertEquals(49, page.items.size)
        assertEquals(50, page.rawCount)
        assertTrue("Pagination must continue using rawCount (50 < 200)", page.offset + page.rawCount < page.total)
    }

    @Test
    fun unverifiedDuplicateWriteHashesStartDisabledUntilUpdated() {
        assertTrue(SpotifyHashProvider.hasVerifiedHash("libraryV3"))
        assertTrue(SpotifyHashProvider.hasVerifiedHash("fetchLibraryTracks"))
        assertTrue(SpotifyHashProvider.hasVerifiedHash("fetchPlaylist"))
        assertFalse(SpotifyHashProvider.hasVerifiedHash("addToPlaylist"))
        assertFalse(SpotifyHashProvider.hasVerifiedHash("removeFromPlaylist"))
        assertFalse(SpotifyHashProvider.hasVerifiedHash("addToLibrary"))
        assertFalse(SpotifyHashProvider.hasVerifiedHash("createPlaylist"))
    }
}
