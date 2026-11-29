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

class ArtistMediaEnrichmentTest {
    @Test
    fun appleMatchKeyFoldsCaseAccentsPunctuationAndDollar() {
        assertEquals("krsna", AppleArtistArtParser.matchKey("KR\$NA"))
        assertEquals("krsna", AppleArtistArtParser.matchKey("Krsna"))
        assertEquals("dojacat", AppleArtistArtParser.matchKey("Doja Cat"))
        assertEquals("rosalia", AppleArtistArtParser.matchKey("ROSALÍA"))
    }

    @Test
    fun appleTitleKeyStripsFeaturesAndDropsTooShort() {
        assertEquals("painthetownred".replace("painthetown", "paintthetown"), AppleArtistArtParser.titleKey("Paint The Town Red (feat. Someone)"))
        assertEquals("astroworld", AppleArtistArtParser.titleKey("Astroworld - Single"))
        assertNull(AppleArtistArtParser.titleKey("War"))
    }

    @Test
    fun appleArtistPageHtmlParsesHeroLogoAndMotionVideo() {
        val html =
            """
            <html><body>
            <script id="serialized-server-data" type="application/json">
            {
              "data": [{
                "header": {
                  "artistLogo": {
                    "dictionary": {
                      "url": "https://is1-ssl.mzstatic.com/image/thumb/logo/{w}x{h}{c}.{f}",
                      "width": 1000,
                      "height": 250
                    }
                  },
                  "artwork": {
                    "dictionary": {
                      "url": "https://is1-ssl.mzstatic.com/image/thumb/Features/hero/{w}x{h}{c}.{f}",
                      "width": 2400,
                      "height": 2400,
                      "bgColor": "121318",
                      "textColor1": "ffffff"
                    }
                  },
                  "videoArtwork": {
                    "dictionary": {
                      "motionArtistSquare1x1": {
                        "video": "https://mvod.itunes.apple.com/itunes-assets/motion/artist.m3u8",
                        "previewFrame": {
                          "bgColor": "1a1c22",
                          "textColor1": "fafafa"
                        }
                      }
                    }
                  }
                }
              }]
            }
            </script>
            </body></html>
            """.trimIndent()

        val art = AppleArtistArtParser.parseArtistPageHtml(830588310L, html)
        assertNotNull(art)
        assertEquals(830588310L, art!!.appleArtistId)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Features/hero/1200x1200bb.jpg", art.heroUrl)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/logo/1000x250bb.png", art.logoUrl)
        assertEquals(4f, art.logoAspect, 0.01f)
        assertEquals("https://mvod.itunes.apple.com/itunes-assets/motion/artist.m3u8", art.videoUrl)
        assertEquals(0xFF1A1C22.toInt(), art.background)
    }

    @Test
    fun wikidataSignatureRejectsNonMusicianHomonymsAndPrefersExactId() {
        val entitiesJson =
            """
            {
              "entities": {
                "Q1": {
                  "labels": { "en": { "value": "Drake" } },
                  "claims": {
                    "P109": [{ "mainsnak": { "datavalue": { "value": "Francis_Drake_sig.svg" } } }]
                  }
                },
                "Q33240": {
                  "labels": { "en": { "value": "Drake" } },
                  "claims": {
                    "P109": [{ "mainsnak": { "datavalue": { "value": "Drake sig.svg" } } }],
                    "P2850": [{ "mainsnak": { "datavalue": { "value": "271256" } } }],
                    "P2397": [{ "mainsnak": { "datavalue": { "value": "UCByOQJjav0CUDwxCk-jVNRQ" } } }]
                  }
                }
              }
            }
            """.trimIndent()

        // Without music IDs, Sir Francis Drake (Q1) must be skipped and rapper Drake (Q33240) chosen.
        val byName =
            ArtistSignatureParser.pickVerifiedSignatureFile(
                entitiesBody = entitiesJson,
                candidateIds = listOf("Q1", "Q33240"),
                artistName = "Drake",
            )
        assertEquals("Drake sig.svg", byName)

        // Exact YouTube channel match wins even when artist display name differs.
        val byChannel =
            ArtistSignatureParser.pickVerifiedSignatureFile(
                entitiesBody = entitiesJson,
                candidateIds = listOf("Q1", "Q33240"),
                artistName = "Aubrey",
                youtubeChannelIds = setOf("UCByOQJjav0CUDwxCk-jVNRQ"),
            )
        assertEquals("Drake sig.svg", byChannel)

        // Non-musician alone yields null.
        val nonMusicianOnly =
            ArtistSignatureParser.pickVerifiedSignatureFile(
                entitiesBody = entitiesJson,
                candidateIds = listOf("Q1"),
                artistName = "Drake",
            )
        assertNull(nonMusicianOnly)
    }

    @Test
    fun wikimediaImageInfoParsesSvgThumbAndRasterScan() {
        val svgJson =
            """
            {
              "query": {
                "pages": {
                  "167419138": {
                    "imageinfo": [{
                      "width": 400,
                      "height": 295,
                      "thumbwidth": 1200,
                      "thumbheight": 885,
                      "thumburl": "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d2/Doja_Cat_sig.svg/1280px-Doja_Cat_sig.svg.png",
                      "url": "https://upload.wikimedia.org/wikipedia/commons/d/d2/Doja_Cat_sig.svg",
                      "mime": "image/svg+xml"
                    }]
                  }
                }
              }
            }
            """.trimIndent()

        val sig = ArtistSignatureParser.parseWikimediaImageInfo(svgJson)
        assertNotNull(sig)
        assertTrue(sig!!.isSvg)
        assertFalse(sig.isRasterScan)
        assertEquals(
            "https://upload.wikimedia.org/wikipedia/commons/d/d2/Doja_Cat_sig.svg",
            sig.imageUrl,
        )
        assertEquals(1200f / 885f, sig.aspect, 0.02f)

        // Verify opaque bounds trimmer finds tight ink box inside transparent canvas
        val canvas = IntArray(100) { 0 }
        canvas[2 * 10 + 3] = 0xFFFFFFFF.toInt()
        canvas[7 * 10 + 8] = 0xFFFFFFFF.toInt()
        val bounds = SignatureInkProcessor.findOpaqueBounds(canvas, 10, 10)
        assertNotNull(bounds)
        assertEquals(PixelBounds(3, 2, 8, 7), bounds)
    }

    @Test
    fun signatureInkTransformsWhitePaperScanAndTransparentPngButSkipsPhoto() {
        // 80% white paper + 20% black ink -> white ink on transparent
        val scan = IntArray(100) { if (it < 80) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        assertTrue(SignatureInkProcessor.transformPixelsInPlace(scan))
        assertEquals(0, scan[0])
        assertEquals(0xFFFFFFFF.toInt(), scan[90])

        // 80% transparent + 20% black ink -> white ink on transparent
        val transparentPng = IntArray(100) { if (it < 80) 0x00000000 else 0xFF101010.toInt() }
        assertTrue(SignatureInkProcessor.transformPixelsInPlace(transparentPng))
        assertEquals(0, transparentPng[0])
        assertEquals(0x00FFFFFF, transparentPng[90] and 0x00FFFFFF)
        assertTrue((transparentPng[90] ushr 24) > 200)

        // Dark photographic background (0% white/transparent) -> untouched
        val photo = IntArray(100) { 0xFF334455.toInt() }
        assertFalse(SignatureInkProcessor.transformPixelsInPlace(photo))
        assertEquals(0xFF334455.toInt(), photo[0])
    }
}
