/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleLogoTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test
    fun cleanAlbumTitleStripsEditionSuffixes() {
        assertEquals("Midnights", TitleLogoParser.cleanAlbumSearchTitle("Midnights (3am Edition)"))
        assertEquals("Brat", TitleLogoParser.cleanAlbumSearchTitle("Brat [Deluxe]"))
        assertEquals("Thriller", TitleLogoParser.cleanAlbumSearchTitle("Thriller - EP"))
        assertEquals("1989", TitleLogoParser.albumMatchKey("1989 (Taylor's Version)"))
    }

    @Test
    fun primaryArtistTakesFirstCredit() {
        assertEquals("Daft Punk", TitleLogoParser.primaryArtist("Daft Punk, Pharrell & Nile"))
        assertEquals("The Weeknd", TitleLogoParser.primaryArtist("The Weeknd"))
    }

    private val albumEntities =
        """
        {
          "entities": {
            "Q1": {
              "labels": { "en": { "value": "After Hours" } },
              "descriptions": { "en": { "value": "2019 video game" } },
              "claims": {
                "P31": [{ "mainsnak": { "datavalue": { "value": { "id": "Q7889" } } } }],
                "P154": [{ "mainsnak": { "datavalue": { "value": "After Hours game.png" } } }]
              }
            },
            "Q2": {
              "labels": { "en": { "value": "After Hours" } },
              "descriptions": { "en": { "value": "2020 studio album by the Weeknd" } },
              "claims": {
                "P31": [{ "mainsnak": { "datavalue": { "value": { "id": "Q482994" } } } }],
                "P154": [
                  { "mainsnak": { "datavalue": { "value": "After Hours logo.jpg" } } },
                  { "mainsnak": { "datavalue": { "value": "After Hours logo.svg" } } }
                ]
              }
            },
            "Q3": {
              "labels": { "en": { "value": "Red" } },
              "descriptions": { "en": { "value": "album" } },
              "claims": {
                "P31": [{ "mainsnak": { "datavalue": { "value": { "id": "Q482994" } } } }],
                "P154": [{ "mainsnak": { "datavalue": { "value": "Red logo.png" } } }],
                "P175": [{ "mainsnak": { "datavalue": { "value": { "id": "Q26876" } } } }]
              }
            }
          }
        }
        """.trimIndent()

    @Test
    fun albumLogoRejectsNonAlbumHomonymsAndVerifiesByDescription() {
        val result =
            TitleLogoParser.findAlbumLogoCandidates(
                entitiesBody = albumEntities,
                candidateIds = listOf("Q1", "Q2"),
                albumTitle = "After Hours (Deluxe)",
                artistName = "The Weeknd",
            )
        assertEquals("After Hours logo.svg", result.verifiedFileName)
    }

    @Test
    fun albumLogoWithoutArtistMatchIsNotGuessed() {
        val result =
            TitleLogoParser.findAlbumLogoCandidates(
                entitiesBody = albumEntities,
                candidateIds = listOf("Q1", "Q2"),
                albumTitle = "After Hours",
                artistName = "Somebody Else",
            )
        assertNull(result.verifiedFileName)
    }

    @Test
    fun albumLogoFallsBackToPerformerLabels() {
        val pending =
            TitleLogoParser.findAlbumLogoCandidates(
                entitiesBody = albumEntities,
                candidateIds = listOf("Q3"),
                albumTitle = "Red",
                artistName = "Taylor Swift",
            )
        assertNull(pending.verifiedFileName)
        assertEquals(1, pending.pendingPerformers.size)

        val performers =
            """
            { "entities": { "Q26876": { "labels": { "en": { "value": "Taylor Swift" } } } } }
            """.trimIndent()
        assertEquals(
            "Red logo.png",
            TitleLogoParser.pickByPerformerLabels(performers, pending.pendingPerformers, "Taylor Swift"),
        )
        assertNull(TitleLogoParser.pickByPerformerLabels(performers, pending.pendingPerformers, "King Crimson"))
    }

    @Test
    fun artistLogoPicksVerifiedMusicianAndPrefersSvg() {
        val entities =
            """
            {
              "entities": {
                "Q10": {
                  "labels": { "en": { "value": "Drake" } },
                  "claims": { "P154": [{ "mainsnak": { "datavalue": { "value": "Drake town.svg" } } }] }
                },
                "Q11": {
                  "labels": { "en": { "value": "Drake" } },
                  "claims": {
                    "P2850": [{ "mainsnak": { "datavalue": { "value": "271256" } } }],
                    "P154": [
                      { "mainsnak": { "datavalue": { "value": "Drake logo.png" } } },
                      { "mainsnak": { "datavalue": { "value": "Drake logo.svg" } } }
                    ]
                  }
                }
              }
            }
            """.trimIndent()
        assertEquals(
            "Drake logo.svg",
            TitleLogoParser.pickVerifiedArtistLogoFile(entities, listOf("Q10", "Q11"), "Drake"),
        )
        assertNull(TitleLogoParser.pickVerifiedArtistLogoFile(entities, listOf("Q10"), "Drake"))
    }

    @Test
    fun wikimediaAssetParsesSvgAndAspect() {
        val body =
            """
            { "query": { "pages": { "1": { "imageinfo": [{
              "thumbwidth": 1000, "thumbheight": 250,
              "thumburl": "https://upload.wikimedia.org/thumb/x.svg.png",
              "url": "https://upload.wikimedia.org/x.svg",
              "mime": "image/svg+xml"
            }] } } } }
            """.trimIndent()
        val asset = TitleLogoParser.parseWikimediaAsset(body)
        assertNotNull(asset)
        assertTrue(asset!!.isSvg)
        assertEquals(4f, asset.aspect, 0.01f)
    }

    @Test
    fun processorStripsWhitePaperAndKeepsInk() {
        val w = 6
        val h = 6
        val pixels = IntArray(w * h) { white }
        pixels[2 * w + 2] = 0xFFFF2020.toInt()
        pixels[3 * w + 3] = 0xFFFF2020.toInt()
        assertTrue(TitleLogoProcessor.processPixelsInPlace(pixels, w, h))
        assertEquals(0, pixels[0])
        assertEquals(0xFFFF2020.toInt(), pixels[2 * w + 2])
    }

    @Test
    fun processorStripsBlackBackdropOfBrightLogo() {
        val w = 6
        val h = 6
        val pixels = IntArray(w * h) { black }
        for (x in 1..4) pixels[3 * w + x] = white
        assertTrue(TitleLogoProcessor.processPixelsInPlace(pixels, w, h))
        assertEquals(0, pixels[0])
        assertEquals(white, pixels[3 * w + 2])
    }

    @Test
    fun processorRejectsOpaquePhotos() {
        val w = 4
        val h = 4
        val pixels = IntArray(w * h) { 0xFF3366AA.toInt() }
        assertFalse(TitleLogoProcessor.processPixelsInPlace(pixels, w, h))
    }

    @Test
    fun processorTintsDarkMonochromeTransparentLogoWhite() {
        val w = 4
        val h = 4
        val pixels = IntArray(w * h)
        pixels[5] = 0xFF101010.toInt()
        pixels[6] = 0xFF101010.toInt()
        assertTrue(TitleLogoProcessor.processPixelsInPlace(pixels, w, h))
        assertEquals(white, pixels[5])
        assertEquals(0, pixels[0])
    }

    @Test
    fun processorKeepsColourfulTransparentLogoUntouched() {
        val w = 4
        val h = 4
        val pixels = IntArray(w * h)
        pixels[5] = 0xFFFF2020.toInt()
        pixels[6] = 0xFFFFC020.toInt()
        assertTrue(TitleLogoProcessor.processPixelsInPlace(pixels, w, h))
        assertEquals(0xFFFF2020.toInt(), pixels[5])
    }

    @Test
    fun processorRejectsBlankImage() {
        val pixels = IntArray(16)
        assertFalse(TitleLogoProcessor.processPixelsInPlace(pixels, 4, 4))
    }
}
