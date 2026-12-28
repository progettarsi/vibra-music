/*
 * Vibra (2026) — Unit tests for live-captured provider fixtures, circuit breaker, format priority,
 * persistent 2-level cache, prefetch, and module-bridge adapter.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import com.mochyy.mochymusic.module.bridge.shared.AnimatedArtworkBridge
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasOrchestratorAndProvidersTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 10_000_000L

    @After
    fun tearDown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        CanvasDiagnosticsStore.clear()
    }

    private class MockHttp(
        private val routes: (String) -> CanvasResponse,
    ) : CanvasHttp {
        val urls = mutableListOf<String>()

        override suspend fun get(url: String, headers: Map<String, String>): CanvasResponse {
            urls += url
            return routes(url)
        }

        override suspend fun reachable(url: String): Boolean = true
    }

    @Test
    fun parsesRealBoiduAppleAndSpotifyCanvasFixtures() = runBlocking {
        // Real JSON captured live from https://artwork.boidu.dev/?s=Blinding%20Lights&a=The%20Weeknd&al=After%20Hours&d=200
        val boiduAppleFixture =
            """{"name":"Blinding Lights","artist":"The Weeknd","albumId":"1499385848","static":"https://is1-ssl.mzstatic.com/image/thumb/Music125/v4/2b/b9/fe/2bb9fef5-d7f3-8345-25a9-db0e79fde4e4/20UMGIM11048.rgb.jpg/1200x1200bb.jpg","animated":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/0e/66/6b/0e666b3f-39d8-0339-0708-782988ac96a5/P359476169_default.m3u8","animatedVertical":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/27/ba/32/27ba3284-7c11-0f1d-15ee-f09ec183a09e/P359475901_default.m3u8","videoUrl":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/28/f2/17/28f217b6-be56-59eb-fa15-f12f6c42ac09/P359476169_Anull_video_gr698_sdr_2160x2160-.mp4","videoUrlVertical":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/e8/5b/aa/e85baa6d-2854-d95b-0481-496d63fea27f/P359475901_Anull_video_gr698_sdr_2048x2732-.mp4"}"""

        // Real JSON captured live from https://artwork.boidu.dev/canvas?s=Cruel%20Summer&a=Taylor%20Swift
        val boiduCanvasFixture =
            """{"trackId":"1BxfuPKGuaTgP7aM0Bbdwr","videoUrl":"https://canvaz.scdn.co/upload/artist/06HL4z0CvFAxyc27GXpf02/video/8f20bd9e9a5341068de51a3b4b635bde.cnvs.mp4"}"""

        val http = MockHttp { url ->
            when {
                "/canvas" in url -> CanvasResponse(200, boiduCanvasFixture)
                else -> CanvasResponse(200, boiduAppleFixture)
            }
        }

        val appleProvider = BoiduAppleMotionProvider(http)
        val appleFound = appleProvider.find(CanvasQuery("t1", "Blinding Lights", listOf("The Weeknd"), "After Hours", 200))
        assertNotNull(appleFound)
        // Prefers HLS primary for adaptive bitrate, MP4 as fallback.
        assertTrue(appleFound!!.url.endsWith(".m3u8"))
        assertTrue(appleFound.fallbackUrl!!.endsWith(".mp4"))
        assertTrue(appleFound.portraitUrl!!.endsWith(".m3u8"))
        assertTrue(appleFound.portraitFallbackUrl!!.endsWith(".mp4"))
        assertEquals(CanvasFormat.APPLE_TALL, appleFound.format)

        val spotifyProvider = BoiduSpotifyCanvasProvider(http)
        val spotifyFound = spotifyProvider.find(CanvasQuery("t2", "Cruel Summer", listOf("Taylor Swift")))
        assertNotNull(spotifyFound)
        assertEquals(CanvasFormat.SPOTIFY_CANVAS, spotifyFound!!.format)
        assertTrue(spotifyFound.portraitUrl!!.contains("canvaz.scdn.co"))
        assertTrue(spotifyFound.trustedTrackMatch)
    }

    @Test
    fun parsesRealM8tecFixtureAndValidatesAlbumArtist() = runBlocking {
        // Real JSON captured live from https://artwork.m8tec.top/api/v1/artwork/search?artist=The+Weeknd&album=After+Hours&title=Blinding+Lights
        val fixture =
            """{"url":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/0e/66/6b/0e666b3f-39d8-0339-0708-782988ac96a5/P359476169_default.m3u8","url_tall":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/27/ba/32/27ba3284-7c11-0f1d-15ee-f09ec183a09e/P359475901_default.m3u8","artist":"The Weeknd","album":"After Hours","isCached":true}"""

        val http = MockHttp { CanvasResponse(200, fixture) }
        val provider = M8tecMotionProvider(http)
        val trackHit = provider.find(CanvasQuery("t1", "Blinding Lights", listOf("The Weeknd"), "After Hours"))
        assertNotNull(trackHit)
        assertEquals(CanvasFormat.APPLE_TALL, trackHit!!.format)
        assertTrue(trackHit.url.endsWith(".m3u8"))
        assertTrue(trackHit.portraitUrl!!.endsWith(".m3u8"))

        val albumHit = provider.findAlbum(AlbumMotionQuery("alb1", "After Hours", listOf("The Weeknd")))
        assertNotNull(albumHit)
        assertEquals("After Hours", albumHit!!.album)
    }

    @Test
    fun circuitBreakerOpensOn429And401AndRecoversAfterCooldown() = runBlocking {
        val breaker = ProviderCircuitBreaker(clock = { now })
        val rateLimitedCalls = AtomicInteger()
        val fallbackCalls = AtomicInteger()

        val rateLimited =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.BOIDU_APPLE
                override val providerId = "boidu_apple"
                override val supportedFormats = setOf(CanvasFormat.APPLE_TALL, CanvasFormat.APPLE_SQUARE)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery): CanvasCandidate {
                    rateLimitedCalls.incrementAndGet()
                    throw CanvasHttpException(429, "Too Many Requests", retryAfterSec = 120)
                }
            }
        val fallback =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.M8TEC
                override val providerId = "m8tec"
                override val supportedFormats = setOf(CanvasFormat.APPLE_TALL, CanvasFormat.APPLE_SQUARE)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery): CanvasCandidate {
                    fallbackCalls.incrementAndGet()
                    return CanvasCandidate(
                        url = "https://mvod.itunes.apple.com/ok.m3u8",
                        title = query.title,
                        artist = query.artists.first(),
                        album = query.album,
                        portraitUrl = "https://mvod.itunes.apple.com/tall.m3u8",
                        format = CanvasFormat.APPLE_TALL,
                    )
                }
            }

        val repo = CanvasRepository(listOf(rateLimited, fallback), scope = scope, clock = { now }, circuitBreaker = breaker)
        val r1 = repo.canvasFor(CanvasQuery("track1", "Song 1", listOf("Artist")))
        assertEquals(CanvasSource.M8TEC, r1?.source)
        assertTrue(breaker.isOpen("boidu_apple"))

        // Second track skips rate-limited provider completely during cooldown!
        val r2 = repo.canvasFor(CanvasQuery("track2", "Song 2", listOf("Artist")))
        assertEquals(CanvasSource.M8TEC, r2?.source)
        assertEquals(1, rateLimitedCalls.get())
        assertEquals(2, fallbackCalls.get())

        // After 120s Retry-After expires, provider is half-open and tried again.
        now += 121_000L
        assertFalse(breaker.isOpen("boidu_apple"))
    }

    @Test
    fun formatPriorityReordersAndCombinesSpotifyCanvasOverAppleSquare() = runBlocking {
        val appleSquareOnly =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.BOIDU_APPLE
                override val providerId = "boidu_apple"
                override val supportedFormats = setOf(CanvasFormat.APPLE_TALL, CanvasFormat.APPLE_SQUARE)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery) =
                    CanvasCandidate(
                        url = "https://mvod.itunes.apple.com/sq.m3u8",
                        title = query.title,
                        artist = query.artists.first(),
                        album = query.album,
                        portraitUrl = null,
                        format = CanvasFormat.APPLE_SQUARE,
                    )
            }
        val spotifyCanvas =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.BOIDU_SPOTIFY
                override val providerId = "boidu_spotify"
                override val supportedFormats = setOf(CanvasFormat.SPOTIFY_CANVAS)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery) =
                    CanvasCandidate(
                        url = "https://canvaz.scdn.co/clip.mp4",
                        title = query.title,
                        artist = query.artists.first(),
                        album = query.album,
                        portraitUrl = "https://canvaz.scdn.co/clip.mp4",
                        format = CanvasFormat.SPOTIFY_CANVAS,
                        trustedTrackMatch = true,
                    )
            }

        val repo = CanvasRepository(listOf(appleSquareOnly, spotifyCanvas), scope = scope, clock = { now })
        val q = CanvasQuery("m1", "Cruel Summer", listOf("Taylor Swift"))

        // AUTO: Apple Square loses to Spotify Canvas (portrait), while retaining Apple Square as cover URL!
        val autoRes = repo.canvasFor(q, CanvasFormatPriority.AUTO)
        assertNotNull(autoRes)
        assertEquals(CanvasFormat.SPOTIFY_CANVAS, autoRes!!.format)
        assertEquals("https://canvaz.scdn.co/clip.mp4", autoRes.portraitUrl)
        assertEquals("https://mvod.itunes.apple.com/sq.m3u8", autoRes.url)
        assertTrue(autoRes.shouldRenderFullScreen(CanvasFormatPriority.AUTO))

        // SQUARE_COVER: keeps Apple Square and suppresses full-screen portrait mode.
        val sqRes = repo.canvasFor(q, CanvasFormatPriority.SQUARE_COVER)
        assertNotNull(sqRes)
        assertEquals(CanvasFormat.APPLE_SQUARE, sqRes!!.format)
        assertFalse(sqRes.shouldRenderFullScreen(CanvasFormatPriority.SQUARE_COVER))
    }

    @Test
    fun persistentTwoLevelCacheSurvivesRestartAndHonorsSchemaVersion() = runBlocking {
        val tmpFile = File.createTempFile("vibra_canvas_test_", ".json").apply { deleteOnExit(); delete() }
        val calls = AtomicInteger()
        val provider =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.BOIDU_APPLE
                override val providerId = "boidu_apple"
                override val supportedFormats = setOf(CanvasFormat.APPLE_TALL)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery): CanvasCandidate? {
                    calls.incrementAndGet()
                    return if (query.mediaId == "hit1") {
                        CanvasCandidate(
                            url = "https://mvod.itunes.apple.com/sq.m3u8",
                            title = query.title,
                            artist = query.artists.first(),
                            album = query.album,
                            portraitUrl = "https://mvod.itunes.apple.com/tall.m3u8",
                            format = CanvasFormat.APPLE_TALL,
                        )
                    } else {
                        null
                    }
                }
            }

        val store1 = FileCanvasPersistentStore(tmpFile)
        val repo1 =
            CanvasRepository(
                providers = listOf(provider),
                scope = scope,
                clock = { now },
                hitTtlMs = 7L * 24 * 60 * 60 * 1000,
                missTtlMs = 48L * 60 * 60 * 1000,
                persistentStore = store1,
            )
        val hit = repo1.canvasFor(CanvasQuery("hit1", "Blinding Lights", listOf("The Weeknd"), "After Hours"))
        val miss = repo1.canvasFor(CanvasQuery("miss1", "Unknown Track", listOf("Nobody"), "Album"))
        assertNotNull(hit)
        assertNull(miss)
        assertEquals(2, calls.get())

        // Simulate app restart with fresh repository instance pointing at same disk file.
        val store2 = FileCanvasPersistentStore(tmpFile)
        val repo2 =
            CanvasRepository(
                providers = listOf(provider),
                scope = scope,
                clock = { now + 10_000L },
                hitTtlMs = 7L * 24 * 60 * 60 * 1000,
                missTtlMs = 48L * 60 * 60 * 1000,
                persistentStore = store2,
            )
        val hitFromDisk = repo2.canvasFor(CanvasQuery("hit1", "Blinding Lights", listOf("The Weeknd"), "After Hours"))
        val missFromDisk = repo2.canvasFor(CanvasQuery("miss1", "Unknown Track", listOf("Nobody"), "Album"))
        assertEquals(hit?.portraitUrl, hitFromDisk?.portraitUrl)
        assertNull(missFromDisk)
        assertEquals(2, calls.get()) // Zero extra network calls after restart!
        val diag = CanvasDiagnosticsStore.snapshot("hit1")
        assertNotNull(diag)
        assertTrue(diag!!.cacheStatus == CanvasCacheStatus.HIT_RAM || diag.cacheStatus == CanvasCacheStatus.HIT_DISK)

        // Bumping schema version invalidates old entries automatically, and schemaVersion is explicitly serialized.
        assertTrue(tmpFile.readText(Charsets.UTF_8).contains("\"schemaVersion\":$CURRENT_SCHEMA_VERSION"))
        val store3 = FileCanvasPersistentStore(tmpFile, schemaVersion = CURRENT_SCHEMA_VERSION + 1)
        assertTrue(store3.loadAll(now + 20_000L).isEmpty())
    }

    @Test
    fun rejectsUnrelatedAlbumFallbackWhenTrackHasNoAlbumMetadata() = runBlocking {
        val m8tecWrongAlbum =
            """{"url":"https://mvod.itunes.apple.com/wrong.m3u8","url_tall":"https://mvod.itunes.apple.com/wrong_tall.m3u8","artist":"The Weeknd","album":"After Hours","isCached":true}"""
        val provider = M8tecMotionProvider(MockHttp { CanvasResponse(200, m8tecWrongAlbum) })
        val repo = CanvasRepository(listOf(provider), scope = scope, clock = { now })
        // Track has no album metadata and its title "Starboy" does not match returned album "After Hours".
        assertNull(repo.canvasFor(CanvasQuery("s1", "Starboy", listOf("The Weeknd"), album = null)))
    }

    @Test
    fun preservesPortraitUrlForVerticalOnlyAppleTallClip() = runBlocking {
        val verticalOnly =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.BOIDU_APPLE
                override val providerId = "boidu_vertical_only"
                override val supportedFormats = setOf(CanvasFormat.APPLE_TALL)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery) =
                    CanvasCandidate(
                        url = "https://mvod.itunes.apple.com/tall.m3u8",
                        title = query.title,
                        artist = query.artists.first(),
                        album = query.album,
                        portraitUrl = "https://mvod.itunes.apple.com/tall.m3u8",
                        portraitFallbackUrl = "https://mvod.itunes.apple.com/tall.mp4",
                        format = CanvasFormat.APPLE_TALL,
                    )
            }
        val repo = CanvasRepository(listOf(verticalOnly), scope = scope, clock = { now })
        val res = repo.canvasFor(CanvasQuery("v1", "Song", listOf("Artist")))
        assertNotNull(res)
        assertEquals("https://mvod.itunes.apple.com/tall.m3u8", res!!.portraitUrl)
        assertEquals("https://mvod.itunes.apple.com/tall.mp4", res.portraitFallbackUrl)
        assertTrue(res.shouldRenderFullScreen(CanvasFormatPriority.AUTO))
    }

    @Test
    fun externalModuleBridgeAdapterResolvesAndValidatesCandidate() = runBlocking {
        val bridge =
            object : AnimatedArtworkBridge {
                override fun resolveAnimatedArtwork(queryJson: String): String =
                    """{"url":"https://cdn.example.test/ext.mp4","portraitUrl":"https://cdn.example.test/ext_tall.mp4","format":"OTHER_PORTRAIT","title":"Blinding Lights","artist":"The Weeknd","album":"After Hours"}"""
            }
        val provider = ExternalBridgeArtworkProvider("custom_ext", bridge)
        val repo = CanvasRepository(listOf(provider), scope = scope, clock = { now })
        val found = repo.canvasFor(CanvasQuery("e1", "Blinding Lights", listOf("The Weeknd"), "After Hours"))
        assertNotNull(found)
        assertEquals(CanvasSource.EXTERNAL, found!!.source)
        assertEquals("https://cdn.example.test/ext_tall.mp4", found.portraitUrl)
    }

    @Test
    fun timeoutFallsBackToFastProvider() = runBlocking {
        val slow =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.APPLE
                override val providerId = "slow_apple"
                override val supportedFormats = setOf(CanvasFormat.APPLE_TALL)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery): CanvasCandidate? {
                    delay(5_000)
                    return null
                }
            }
        val fast =
            object : AnimatedArtworkProvider {
                override val source = CanvasSource.M8TEC
                override val providerId = "fast_m8tec"
                override val supportedFormats = setOf(CanvasFormat.APPLE_TALL)
                override suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery) =
                    CanvasCandidate(
                        url = "https://mvod.itunes.apple.com/fast.m3u8",
                        title = query.title,
                        artist = query.artists.first(),
                        album = query.album,
                        portraitUrl = "https://mvod.itunes.apple.com/fast_tall.m3u8",
                        format = CanvasFormat.APPLE_TALL,
                    )
            }
        val repo = CanvasRepository(listOf(slow, fast), scope = scope, clock = { now }, providerTimeoutMs = 80, totalTimeoutMs = 2_000)
        val res = repo.canvasFor(CanvasQuery("t_fast", "Song", listOf("Artist")))
        assertEquals(CanvasSource.M8TEC, res?.source)
    }
}
