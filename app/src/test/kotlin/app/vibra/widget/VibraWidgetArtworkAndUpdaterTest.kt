/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.content.ServiceConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraWidgetArtworkAndUpdaterTest {
    private val black = 0xFF000000.toInt()
    private val nearBlackJpegNoise = 0xFF101010.toInt()
    private val jpegRingingRow = 0xFF161616.toInt()
    private val vividPurple = 0xFF6A4C93.toInt()
    private val vividRed = 0xFFE01822.toInt()
    private val darkRedSky = 0xFF1C0105.toInt()

    private fun image(
        width: Int,
        height: Int,
        pixel: (x: Int, y: Int) -> Int,
    ): IntArray = IntArray(width * height) { i -> pixel(i % width, i / width) }

    // ── 1:1 Crop & Letterbox / Pillarbox Trimming ─────────────────────────────

    @Test
    fun `hqdefault 4x3 letterboxed video thumbnail trims top and bottom black bars into true 1x1 square`() {
        // 480x360 (4:3) with 16:9 content inside -> 45px black bars top & bottom -> 480x270 content.
        val pixels =
            image(480, 360) { _, y ->
                if (y < 45 || y >= 315) black else vividPurple
            }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 480, 360)
        assertEquals(270, crop.width)
        assertEquals(270, crop.height)
        assertEquals(45, crop.top)
        assertEquals(315, crop.bottom)
        assertEquals(105, crop.left)
        assertEquals(375, crop.right)
    }

    @Test
    fun `hqdefault with 1px JPEG ringing seam at row 45 trims bars cleanly without black hairline`() {
        val pixels =
            image(480, 360) { x, y ->
                when {
                    y < 44 || y >= 316 -> nearBlackJpegNoise
                    y == 44 || y == 315 -> if (x % 12 == 0) vividPurple else jpegRingingRow
                    else -> vividPurple
                }
            }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 480, 360)
        assertEquals(crop.width, crop.height)
        assertTrue("Expected top >= 45 to trim JPEG seam, got ${crop.top}", crop.top >= 45)
        assertTrue("Expected bottom <= 315 to trim JPEG seam, got ${crop.bottom}", crop.bottom <= 315)
        assertEquals(270, crop.height)
    }

    @Test
    fun `16x9 video thumbnail without black bars crops centered 1x1 square`() {
        val pixels = image(320, 180) { _, _ -> vividPurple }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 320, 180)
        assertEquals(VibraWidgetArtworkLoader.CropRect(70, 0, 250, 180), crop)
    }

    @Test
    fun `16x9 cinema 2_39x1 letterboxed music video trims cinema bars before taking 1x1 square`() {
        val pixels =
            image(320, 180) { _, y ->
                if (y < 23 || y >= 157) black else vividRed
            }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 320, 180)
        assertEquals(134, crop.width)
        assertEquals(134, crop.height)
        assertEquals(23, crop.top)
        assertEquals(157, crop.bottom)
    }

    @Test
    fun `16x9 pillarboxed square album cover trims left and right black bars cleanly`() {
        val pixels =
            image(320, 180) { x, _ ->
                if (x < 70 || x >= 250) black else vividRed
            }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 320, 180)
        assertEquals(VibraWidgetArtworkLoader.CropRect(70, 0, 250, 180), crop)
    }

    @Test
    fun `4x3 hqdefault containing 1x1 album art inside 16x9 frame trims both letterbox and pillarbox`() {
        // 480x360 with 45px black top/bottom AND 105px black left/right -> pure 270x270 square center.
        val pixels =
            image(480, 360) { x, y ->
                if (y < 45 || y >= 315 || x < 105 || x >= 375) black else vividRed
            }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 480, 360)
        assertEquals(VibraWidgetArtworkLoader.CropRect(105, 45, 375, 315), crop)
    }

    @Test
    fun `already square album cover preserves intentional black borders without zooming`() {
        val pixels =
            image(200, 200) { _, y ->
                if (y < 40 || y >= 160) black else vividPurple
            }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 200, 200)
        assertEquals(VibraWidgetArtworkLoader.CropRect(0, 0, 200, 200), crop)
    }

    @Test
    fun `non-square image with dark coloured bands is not misclassified as letterbox`() {
        val pixels =
            image(160, 120) { _, y ->
                if (y < 15 || y >= 105) darkRedSky else vividRed
            }

        val crop = VibraWidgetArtworkLoader.computeSquareCropRect(pixels, 160, 120)
        assertEquals(VibraWidgetArtworkLoader.CropRect(20, 0, 140, 120), crop)
    }

    // ── URL Normalization & YouTube Thumbnail Upgrade ─────────────────────────

    @Test
    fun `ytimg hqdefault prefers crisp 16x9 hq720 first and falls back to hqdefault`() {
        val candidates = VibraWidgetArtworkLoader.resolveCandidateUrls("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg")
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg",
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            ),
            candidates,
        )
    }

    @Test
    fun `ytimg maxresdefault falls back through hq720 and hqdefault`() {
        val candidates = VibraWidgetArtworkLoader.resolveCandidateUrls("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg")
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg",
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            ),
            candidates,
        )
    }

    @Test
    fun `google cdn low-res cover upgrades to FETCH_SIZE_PX and keeps raw url as fallback`() {
        val raw = "https://lh3.googleusercontent.com/abc123=w120-h120-l90-rj"
        val candidates = VibraWidgetArtworkLoader.resolveCandidateUrls(raw)
        assertEquals(2, candidates.size)
        assertTrue(candidates.first().contains("w544-h544"))
        assertEquals(raw, candidates.last())
    }

    @Test
    fun `youtube 120x90 grey stub placeholder is detected only on upgraded ytimg variants`() {
        assertTrue(VibraWidgetArtworkLoader.isYouTubePlaceholder("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", 120, 90))
        assertTrue(VibraWidgetArtworkLoader.isYouTubePlaceholder("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", 120, 90))
        assertFalse(VibraWidgetArtworkLoader.isYouTubePlaceholder("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", 1280, 720))
        assertFalse(VibraWidgetArtworkLoader.isYouTubePlaceholder("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", 120, 90))
    }

    // ── Best-Cover Upgrade & Play/Pause Fast Cache Reuse ──────────────────────

    @Test
    fun `play and pause toggles with identical best cover reuse cached artwork and palette`() =
        runBlocking {
            val initialPalette = VibraWidgetPalette(accentColor = 0xFF7C3AED.toInt())
            val previous =
                VibraWidgetSnapshot(
                    trackKey = VibraWidgetSnapshot.buildTrackKey("song_1", "https://apple.example/hd.jpg"),
                    title = "Track",
                    artist = "Artist",
                    isPlaying = true,
                    hasTrack = true,
                    artPath = "/cache/art_v2_hd.jpg",
                    palette = initialPalette,
                )

            var loaderCalls = 0
            var paletteCalls = 0
            val result =
                VibraWidgetUpdater.resolveArtworkUpdate(
                    previous = previous,
                    previousArtwork = "CACHED_BITMAP",
                    mediaId = "song_1",
                    candidateUrls = listOf("https://apple.example/hd.jpg", "https://ytm.example/raw.jpg"),
                    loader = {
                        loaderCalls++
                        error("Should not re-fetch on Play/Pause toggle")
                    },
                    paletteExtractor = {
                        paletteCalls++
                        error("Should not re-extract palette on Play/Pause toggle")
                    },
                )

            assertFalse(result.fetchedNewArtwork)
            assertEquals(0, loaderCalls)
            assertEquals(0, paletteCalls)
            assertEquals("CACHED_BITMAP", result.artwork)
            assertEquals("/cache/art_v2_hd.jpg", result.artPath)
            assertEquals(initialPalette, result.palette)
        }

    @Test
    fun `upgraded cover for same track reloads artwork and recomputes palette`() =
        runBlocking {
            val videoPalette = VibraWidgetPalette(accentColor = 0xFF222222.toInt())
            val upgradedPalette = VibraWidgetPalette(accentColor = 0xFFE11D48.toInt())
            val previous =
                VibraWidgetSnapshot(
                    trackKey = VibraWidgetSnapshot.buildTrackKey("vid_42", "https://i.ytimg.com/vi/vid_42/hqdefault.jpg"),
                    title = "Music Video",
                    artist = "Artist",
                    isPlaying = true,
                    hasTrack = true,
                    artPath = "/cache/art_v2_video.jpg",
                    palette = videoPalette,
                )

            val loadedUrls = mutableListOf<String>()
            val result =
                VibraWidgetUpdater.resolveArtworkUpdate(
                    previous = previous,
                    previousArtwork = "VIDEO_BITMAP",
                    mediaId = "vid_42",
                    candidateUrls =
                        listOf(
                            "https://is1-ssl.mzstatic.com/image/thumb/1000x1000bb.jpg",
                            "https://i.ytimg.com/vi/vid_42/hqdefault.jpg",
                        ),
                    loader = { url ->
                        loadedUrls += url
                        Triple("APPLE_HD_BITMAP", "/cache/art_v2_apple.jpg", url)
                    },
                    paletteExtractor = { bmp ->
                        assertEquals("APPLE_HD_BITMAP", bmp)
                        upgradedPalette
                    },
                )

            assertTrue(result.fetchedNewArtwork)
            assertEquals(listOf("https://is1-ssl.mzstatic.com/image/thumb/1000x1000bb.jpg"), loadedUrls)
            assertEquals("APPLE_HD_BITMAP", result.artwork)
            assertEquals("/cache/art_v2_apple.jpg", result.artPath)
            assertEquals(upgradedPalette, result.palette)
            assertEquals(
                VibraWidgetSnapshot.buildTrackKey("vid_42", "https://is1-ssl.mzstatic.com/image/thumb/1000x1000bb.jpg"),
                result.trackKey,
            )
        }

    @Test
    fun `evicted cache file for same trackKey refetches instead of staying blank`() =
        runBlocking {
            val previous =
                VibraWidgetSnapshot(
                    trackKey = VibraWidgetSnapshot.buildTrackKey("song_9", "https://example.com/cover.jpg"),
                    hasTrack = true,
                    artPath = "/cache/deleted.jpg",
                )
            val newPalette = VibraWidgetPalette(accentColor = 0xFF0EA5E9.toInt())

            val result =
                VibraWidgetUpdater.resolveArtworkUpdate(
                    previous = previous,
                    previousArtwork = null,
                    mediaId = "song_9",
                    candidateUrls = listOf("https://example.com/cover.jpg"),
                    loader = { url -> Triple("RELOADED_BITMAP", "/cache/art_v2_reloaded.jpg", url) },
                    paletteExtractor = { newPalette },
                )

            assertTrue(result.fetchedNewArtwork)
            assertEquals("RELOADED_BITMAP", result.artwork)
            assertEquals(newPalette, result.palette)
        }

    @Test
    fun `transient failure loading upgraded cover for same track preserves existing working artwork and palette`() =
        runBlocking {
            val workingPalette = VibraWidgetPalette(accentColor = 0xFF10B981.toInt())
            val previous =
                VibraWidgetSnapshot(
                    trackKey = VibraWidgetSnapshot.buildTrackKey("song_7", "https://ytm.example/ok.jpg"),
                    hasTrack = true,
                    artPath = "/cache/art_v2_ok.jpg",
                    palette = workingPalette,
                )

            val result =
                VibraWidgetUpdater.resolveArtworkUpdate(
                    previous = previous,
                    previousArtwork = "WORKING_BITMAP",
                    mediaId = "song_7",
                    candidateUrls = listOf("https://apple.example/unreachable.jpg"),
                    loader = { null },
                    paletteExtractor = { error("Should not extract palette on load failure") },
                )

            assertFalse(result.fetchedNewArtwork)
            assertEquals("WORKING_BITMAP", result.artwork)
            assertEquals("/cache/art_v2_ok.jpg", result.artPath)
            assertEquals(workingPalette, result.palette)
            assertEquals(previous.trackKey, result.trackKey)
        }

    @Test
    fun `new track falls back cleanly when primary best url fails and never leaks previous track artwork`() =
        runBlocking {
            val previous =
                VibraWidgetSnapshot(
                    trackKey = VibraWidgetSnapshot.buildTrackKey("old_song", "https://example.com/old.jpg"),
                    hasTrack = true,
                    artPath = "/cache/art_v2_old.jpg",
                )
            val fallbackPalette = VibraWidgetPalette(accentColor = 0xFFF59E0B.toInt())

            val fallbackHit =
                VibraWidgetUpdater.resolveArtworkUpdate(
                    previous = previous,
                    previousArtwork = "OLD_BITMAP",
                    mediaId = "new_song",
                    candidateUrls = listOf("https://apple.example/404.jpg", "https://ytm.example/fallback.jpg"),
                    loader = { url ->
                        if (url.contains("fallback")) {
                            Triple("FALLBACK_BITMAP", "/cache/art_v2_fallback.jpg", url)
                        } else {
                            null
                        }
                    },
                    paletteExtractor = { fallbackPalette },
                )

            assertTrue(fallbackHit.fetchedNewArtwork)
            assertEquals("FALLBACK_BITMAP", fallbackHit.artwork)
            assertEquals(VibraWidgetSnapshot.buildTrackKey("new_song", "https://ytm.example/fallback.jpg"), fallbackHit.trackKey)

            val totalMiss =
                VibraWidgetUpdater.resolveArtworkUpdate(
                    previous = previous,
                    previousArtwork = "OLD_BITMAP",
                    mediaId = "other_song",
                    candidateUrls = listOf("https://apple.example/404.jpg"),
                    loader = { null },
                    paletteExtractor = { fallbackPalette },
                )
            assertNull(totalMiss.artwork)
            assertNull(totalMiss.artPath)
            assertEquals(VibraWidgetPalette.Default, totalMiss.palette)
        }

    @Test
    fun `extractMediaId parses mediaId safely from trackKey`() {
        assertEquals("abc123", VibraWidgetSnapshot.extractMediaId("abc123|https://example.com/a.jpg"))
        assertNull(VibraWidgetSnapshot.extractMediaId("|https://example.com/a.jpg"))
        assertNull(VibraWidgetSnapshot.extractMediaId(null))
    }

    // ── Live Service Sync Connection Lifecycle (Anti-Leak) ───────────────────

    @Test
    fun `requestLiveSyncWithService skips bindService when service is stopped`() =
        runBlocking {
            var bindCalls = 0
            var unbindCalls = 0
            var connectedCalls = 0

            requestLiveSyncWithService(
                isServiceActive = { false },
                bind = {
                    bindCalls++
                    true
                },
                unbind = { unbindCalls++ },
                onConnected = { connectedCalls++ },
                timeoutMs = 200L,
            )

            assertEquals(0, bindCalls)
            assertEquals(0, unbindCalls)
            assertEquals(0, connectedCalls)
        }

    @Test
    fun `requestLiveSyncWithService invokes onConnected and unbinds exactly once`() =
        runBlocking {
            var bindCalls = 0
            var unbindCalls = 0
            var connectedCalls = 0

            requestLiveSyncWithService(
                isServiceActive = { true },
                bind = { conn ->
                    bindCalls++
                    conn.onServiceConnected(null, null)
                    true
                },
                unbind = { unbindCalls++ },
                onConnected = { connectedCalls++ },
                timeoutMs = 500L,
            )

            assertEquals(1, bindCalls)
            assertEquals(1, connectedCalls)
            assertEquals(1, unbindCalls)
        }

    @Test
    fun `requestLiveSyncWithService unbinds once immediately when bindService returns false`() =
        runBlocking {
            var bindCalls = 0
            var unbindCalls = 0
            var connectedCalls = 0

            requestLiveSyncWithService(
                isServiceActive = { true },
                bind = {
                    bindCalls++
                    false
                },
                unbind = { unbindCalls++ },
                onConnected = { connectedCalls++ },
                timeoutMs = 5_000L,
            )

            assertEquals(1, bindCalls)
            assertEquals(0, connectedCalls)
            assertEquals(1, unbindCalls)
        }

    @Test
    fun `requestLiveSyncWithService unbinds immediately on onNullBinding and onBindingDied`() =
        runBlocking {
            var nullUnbindCalls = 0
            requestLiveSyncWithService(
                isServiceActive = { true },
                bind = { conn ->
                    conn.onNullBinding(null)
                    true
                },
                unbind = { nullUnbindCalls++ },
                onConnected = { error("onConnected should not run on null binding") },
                timeoutMs = 5_000L,
            )
            assertEquals(1, nullUnbindCalls)

            var diedUnbindCalls = 0
            requestLiveSyncWithService(
                isServiceActive = { true },
                bind = { conn ->
                    conn.onBindingDied(null)
                    true
                },
                unbind = { diedUnbindCalls++ },
                onConnected = { error("onConnected should not run on binding died") },
                timeoutMs = 5_000L,
            )
            assertEquals(1, diedUnbindCalls)
        }

    @Test
    fun `requestLiveSyncWithService unbinds on timeout and ignores late onServiceConnected`() =
        runBlocking {
            var captured: ServiceConnection? = null
            var unbindCalls = 0
            var connectedCalls = 0

            requestLiveSyncWithService(
                isServiceActive = { true },
                bind = { conn ->
                    captured = conn
                    true
                },
                unbind = { unbindCalls++ },
                onConnected = { connectedCalls++ },
                timeoutMs = 30L,
            )

            assertEquals(1, unbindCalls)
            assertEquals(0, connectedCalls)

            // Simulate a late callback arriving after timeout already unbound the connection.
            captured!!.onServiceConnected(null, null)
            assertEquals(1, unbindCalls)
            assertEquals(0, connectedCalls)
        }

    @Test
    fun `requestLiveSyncWithService unbinds cleanly when coroutine is cancelled`() =
        runBlocking {
            val boundSignal = CompletableDeferred<Unit>()
            var unbindCalls = 0

            val job =
                launch {
                    requestLiveSyncWithService(
                        isServiceActive = { true },
                        bind = {
                            boundSignal.complete(Unit)
                            true
                        },
                        unbind = { unbindCalls++ },
                        onConnected = {},
                        timeoutMs = 5_000L,
                    )
                }

            boundSignal.await()
            job.cancelAndJoin()
            assertEquals(1, unbindCalls)
        }

    @Test
    fun `filterPersistedStateForBlockedArtists prunes blocked queue rows and preserves unblocked current track`() {
        val current =
            VibraWidgetSnapshot(
                trackKey = "s1|https://art/1.jpg",
                title = "Keep Me",
                artist = "Good Artist",
                artistIds = listOf("UC_good"),
                isPlaying = false,
                hasTrack = true,
                artPath = "/cache/1.jpg",
            )
        val queue =
            WidgetQueue(
                upcoming =
                    listOf(
                        QueueEntry(1, "s2", "Blocked By Id", "Someone", 200, "https://art/2.jpg", listOf("UC_bad")),
                        QueueEntry(2, "s3", "Still Good", "Another Good", 180, "https://art/3.jpg", listOf("UC_ok")),
                        QueueEntry(3, "s4", "Blocked By Name", "Bad Bunny", 210, "https://art/4.jpg", emptyList()),
                    ),
                total = 3,
            )

        val (filteredSnapshot, filteredQueue) =
            VibraWidgetUpdater.filterPersistedStateForBlockedArtists(
                snapshot = current,
                queue = queue,
                blockedArtistIds = setOf("UC_bad"),
                blockedArtistNames = setOf("Bad Bunny"),
            )

        assertEquals(current, filteredSnapshot)
        assertEquals(listOf("s3"), filteredQueue.upcoming.map { it.id })
        assertEquals(1, filteredQueue.total)
    }

    @Test
    fun `filterPersistedStateForBlockedArtists promotes next unblocked track or falls back to Idle`() {
        val blockedCurrent =
            VibraWidgetSnapshot(
                trackKey = "s1|https://art/1.jpg",
                title = "Blocked Song",
                artist = "Blocked Artist",
                artistIds = listOf("UC_bad"),
                isPlaying = false,
                hasTrack = true,
                artPath = "/cache/1.jpg",
            )
        val queueWithFallback =
            WidgetQueue(
                upcoming =
                    listOf(
                        QueueEntry(1, "s2", "Next Good", "Good Artist", 200, "https://art/2.jpg", listOf("UC_good")),
                        QueueEntry(2, "s3", "Third Good", "Good Artist 2", 180, "https://art/3.jpg", listOf("UC_good2")),
                    ),
                total = 2,
            )

        val (promoted, promotedQueue) =
            VibraWidgetUpdater.filterPersistedStateForBlockedArtists(
                snapshot = blockedCurrent,
                queue = queueWithFallback,
                blockedArtistIds = setOf("UC_bad"),
                blockedArtistNames = emptySet(),
            )

        assertTrue(promoted.hasTrack)
        assertFalse(promoted.isPlaying)
        assertEquals("Next Good", promoted.title)
        assertEquals(listOf("UC_good"), promoted.artistIds)
        assertNull(promoted.artPath)
        assertEquals(listOf("s3"), promotedQueue.upcoming.map { it.id })

        val (idle, emptyQueue) =
            VibraWidgetUpdater.filterPersistedStateForBlockedArtists(
                snapshot = blockedCurrent,
                queue = WidgetQueue(upcoming = listOf(QueueEntry(1, "s2", "Also Blocked", "Blocked Artist", 120, null, listOf("UC_bad"))), total = 1),
                blockedArtistIds = setOf("UC_bad"),
                blockedArtistNames = emptySet(),
            )

        assertEquals(VibraWidgetSnapshot.Idle, idle)
        assertEquals(WidgetQueue(), emptyQueue)
    }
}
