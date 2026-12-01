/*
 * Vibra (2026) — Unit tests for album-level motion artwork lookup and caching.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private class AlbumFakeHttp(
    private val routes: (String) -> CanvasResponse?,
) : CanvasHttp {
    val requests = mutableListOf<String>()

    override suspend fun get(url: String, headers: Map<String, String>): CanvasResponse {
        requests += url
        return routes(url) ?: CanvasResponse(404, null)
    }

    override suspend fun reachable(url: String) = false
}

private class StaticTokens(private val value: String? = "token") : AppleTokenSource {
    override suspend fun token() = value
    override fun reject(token: String) = Unit
}

class AlbumMotionRepositoryTest {
    private val query = AlbumMotionQuery("MPREb_midnights", "Midnights", listOf("Taylor Swift"))

    @Test
    fun appleAlbumLookupReadsInlineSquareAndFallback() = runBlocking {
        val searchBody =
            """{"results":{"albums":{"data":[{"id":"1650000000","attributes":{
            "name":"Midnights","artistName":"Taylor Swift",
            "editorialVideo":{
                "motionDetailSquare":{"video":"https://mvod.example.test/square/master.m3u8"},
                "motionDetailTall":{"video":"https://mvod.example.test/tall/master.m3u8"}
            }}}]}}}"""
        val http = AlbumFakeHttp { url -> if ("types=albums" in url) CanvasResponse(200, searchBody) else null }

        val found = AppleMotionProvider(http, StaticTokens(), "us").findAlbum(query)
        assertEquals("https://mvod.example.test/square/master.m3u8", found?.url)
        assertEquals("https://mvod.example.test/tall/master.m3u8", found?.fallbackUrl)
        assertEquals("Midnights", found?.album)
        assertEquals(1, http.requests.size)
    }

    @Test
    fun appleAlbumLookupFetchesAlbumDetailWhenEditorialVideoFieldMissing() = runBlocking {
        val searchBody =
            """{"results":{"albums":{"data":[{"id":"1650000000","attributes":{
            "name":"Midnights","artistName":"Taylor Swift"}}]}}}"""
        val detailBody =
            """{"data":[{"id":"1650000000","attributes":{"name":"Midnights","artistName":"Taylor Swift",
            "editorialVideo":{"motionSquareVideo1x1":{"video":"https://mvod.example.test/sq/master.m3u8"}}}}]}"""
        val http =
            AlbumFakeHttp { url ->
                when {
                    "/search" in url -> CanvasResponse(200, searchBody)
                    "/albums/1650000000" in url -> CanvasResponse(200, detailBody)
                    else -> null
                }
            }

        val found = AppleMotionProvider(http, StaticTokens(), "us").findAlbum(query)
        assertEquals("https://mvod.example.test/sq/master.m3u8", found?.url)
        assertEquals(2, http.requests.size)
    }

    @Test
    fun appleAlbumLookupRejectsDifferentEditionAndWrongArtist() = runBlocking {
        val searchBody =
            """{"results":{"albums":{"data":[
            {"id":"1","attributes":{"name":"Midnights (3am Edition)","artistName":"Taylor Swift",
              "editorialVideo":{"motionDetailSquare":{"video":"https://mvod.example.test/a.m3u8"}}}},
            {"id":"2","attributes":{"name":"Midnights","artistName":"Other Artist",
              "editorialVideo":{"motionDetailSquare":{"video":"https://mvod.example.test/b.m3u8"}}}}
            ]}}}"""
        val http = AlbumFakeHttp { CanvasResponse(200, searchBody) }

        assertNull(AppleMotionProvider(http, StaticTokens(), "us").findAlbum(query))
    }

    @Test
    fun tidalAlbumLookupExpandsVideoCoverUuid() = runBlocking {
        val uuid = "12345678-1234-1234-1234-1234567890ab"
        val body =
            """{"albums":{"items":[
            {"title":"Midnights","artists":[{"name":"Taylor Swift"}],"videoCover":"$uuid"}
            ]}}"""
        val http = AlbumFakeHttp { url -> if ("types=ALBUMS" in url) CanvasResponse(200, body) else null }

        val found = TidalMotionProvider(http, "embed", "US").findAlbum(query)
        assertEquals(
            "https://resources.tidal.com/videos/12345678/1234/1234/1234/1234567890ab/1280x1280.mp4",
            found?.url,
        )
    }

    @Test
    fun repositoryFallsBackToSecondProviderAndCachesResult() = runBlocking {
        var appleCalls = 0
        var tidalCalls = 0
        val failingApple =
            object : AlbumMotionProvider {
                override val source = CanvasSource.APPLE
                override suspend fun findAlbum(query: AlbumMotionQuery): AlbumMotionCandidate? {
                    appleCalls++
                    throw IOException("network error")
                }
            }
        val tidal =
            object : AlbumMotionProvider {
                override val source = CanvasSource.TIDAL
                override suspend fun findAlbum(query: AlbumMotionQuery): AlbumMotionCandidate {
                    tidalCalls++
                    return AlbumMotionCandidate(
                        url = "https://resources.tidal.com/videos/a/b/c/d/e/1280x1280.mp4",
                        artist = "Taylor Swift",
                        album = "Midnights",
                    )
                }
            }

        val repo = AlbumMotionRepository(listOf(failingApple, tidal))
        val first = repo.motionFor(query)
        val second = repo.motionFor(query)

        assertEquals(CanvasSource.TIDAL, first?.source)
        assertEquals(first, second)
        assertEquals(first, repo.cached(query.albumId))
        assertEquals(1, appleCalls)
        assertEquals(1, tidalCalls)
    }

    @Test
    fun repositoryRejectsUnacceptableUrlsAndMismatchedMetadata() = runBlocking {
        val badProvider =
            object : AlbumMotionProvider {
                override val source = CanvasSource.APPLE
                override suspend fun findAlbum(query: AlbumMotionQuery) =
                    AlbumMotionCandidate(
                        url = "http://insecure.example.test/video.m3u8",
                        artist = "Taylor Swift",
                        album = "Midnights",
                    )
            }
        val repo = AlbumMotionRepository(listOf(badProvider))
        assertNull(repo.motionFor(query))
    }
}
