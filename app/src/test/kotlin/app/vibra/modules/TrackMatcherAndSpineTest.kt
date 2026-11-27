/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.TrackMatcher
import app.vibra.modules.quickjs.SpineIndexParser
import app.vibra.modules.quickjs.SpineStreamResponse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackMatcherAndSpineTest {

    @Test
    fun trackMatcherPrefersStereoOverAtmosWhenNotRequested() {
        val query = ExternalTrackQuery(
            title = "Blinding Lights (Remastered)",
            artists = listOf("The Weeknd"),
            durationMs = 200_000L,
        )
        val candidates = listOf(
            TrackMatcher.Candidate(
                id = "atmos-1",
                title = "Blinding Lights",
                artist = "The Weeknd",
                durationMs = 200_000L,
                isDolbyAtmos = true,
            ),
            TrackMatcher.Candidate(
                id = "stereo-1",
                title = "Blinding Lights",
                artist = "The Weeknd",
                durationMs = 200_000L,
                isDolbyAtmos = false,
            ),
        )
        val stereoFirst = TrackMatcher.ranked(query, candidates, preferAtmos = false)
        assertEquals("stereo-1", stereoFirst.first().candidate.id)

        val atmosFirst = TrackMatcher.ranked(query, candidates, preferAtmos = true)
        assertEquals("atmos-1", atmosFirst.first().candidate.id)
    }

    @Test
    fun trackMatcherPenalizesRemixAgainstOriginal() {
        val query = ExternalTrackQuery(title = "Creep", artists = listOf("Radiohead"), durationMs = 238_000L)
        val remix = TrackMatcher.Candidate(id = "r", title = "Creep (Remix)", artist = "Radiohead", durationMs = 238_000L)
        val original = TrackMatcher.Candidate(id = "o", title = "Creep", artist = "Radiohead", durationMs = 238_000L)
        assertTrue(TrackMatcher.score(query, original) > TrackMatcher.score(query, remix))
    }

    @Test
    fun spineIndexParserReadsCategoryKeysAndExcludesArtworksAndTesting() {
        val indexJson = """
            {
              "category:music": [
                { "id": "monochrome", "name": "Monochrome", "download": "monochrome.js", "labels": ["LOSSLESS", "HI-RES"] }
              ],
              "category:artworks": [
                { "id": "art1", "name": "Art", "download": "art.js" }
              ],
              "category:testing": [
                { "id": "test1", "name": "Test", "download": "test.js" }
              ]
            }
        """.trimIndent()
        assertTrue(SpineIndexParser.isIndexJson(indexJson))
        val parsed = SpineIndexParser.parseModules(indexJson)
        assertEquals(1, parsed.size)
        assertEquals("monochrome", parsed.first().id)
        assertTrue(parsed.first().isLossless)
    }

    @Test
    fun spineStreamResponseParsesErrorAndUrlFallback() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
        val errorResp = json.decodeFromString(
            SpineStreamResponse.serializer(),
            """{"streamUrl":null,"error":"Track unavailable in region"}""",
        )
        assertNull(errorResp.streamUrl)
        assertEquals("Track unavailable in region", errorResp.error)

        val fallbackResp = json.decodeFromString(
            SpineStreamResponse.serializer(),
            """{"url":"https://tracks.monochrome.st/track/123"}""",
        )
        assertEquals("https://tracks.monochrome.st/track/123", fallbackResp.fallbackUrl)
    }
}
