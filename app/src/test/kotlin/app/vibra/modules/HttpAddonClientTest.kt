/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.http.BitChordExclusiveAuthException
import app.vibra.modules.http.HttpAddonClient
import app.vibra.modules.http.HttpAddonManifest
import app.vibra.modules.http.HttpSearchResponse
import app.vibra.modules.http.HttpStreamResponse
import app.vibra.modules.security.ModuleUrlGuard
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpAddonClientTest {

    @Test
    fun normalizeBasePreservesTokenPathAndStripsManifestJson() {
        assertEquals(
            "https://losslessbridge.velixir.run/u/abc123",
            HttpAddonClient.normalizeBase("https://losslessbridge.velixir.run/u/abc123/manifest.json"),
        )
        assertEquals(
            "https://losslessbridge.velixir.run/u/abc123",
            HttpAddonClient.normalizeBase("https://losslessbridge.velixir.run/u/abc123/"),
        )
    }

    @Test
    fun redactUrlNeverExposesTokenPath() {
        val redacted = ModuleUrlGuard.redactUrl("https://losslessbridge.velixir.run/u/super-secret-token/search?q=test")
        assertEquals("https://losslessbridge.velixir.run/***", redacted)
        assertFalse("super-secret-token" in redacted)
    }

    @Test
    fun streamParserDetectsDashWithoutMpdExtensionAndAtmosAndQualityLabels() {
        val client = HttpAddonClient(
            rawBaseUrl = "https://addon.example.com",
            moduleId = "http.test",
            moduleName = "Test Addon",
            baseHttpClient = okhttp3.OkHttpClient(),
        )
        val stream = client.toExternalAudioStream(
            response = HttpStreamResponse(
                url = "https://im-fa.manifest.tidal.com/1/manifests/opaque-id",
                format = "dash",
                quality = "Tidal · Hi-Res FLAC (DASH) 24-bit 96 kHz",
                codec = "flac",
            ),
            matchedTitle = "Test",
            matchedArtist = "Artist",
            matchedDurationMs = 200_000L,
            confidence = 0.95f,
            allowsDownload = true,
            requiresLosslessOutput = false,
        )!!
        assertEquals(ExternalStreamFormat.DASH, stream.format)
        assertEquals("FLAC", stream.codec)
        assertEquals(24, stream.bitDepth)
        assertEquals(96_000, stream.sampleRateHz)
    }

    @Test
    fun encryptedStreamIsRejected() {
        val client = HttpAddonClient(
            rawBaseUrl = "https://addon.example.com",
            moduleId = "http.test",
            moduleName = "Test Addon",
            baseHttpClient = okhttp3.OkHttpClient(),
        )
        val encrypted = client.toExternalAudioStream(
            response = HttpStreamResponse(
                url = "https://cdn.example.com/song.flac",
                encrypted = kotlinx.serialization.json.JsonPrimitive(true),
            ),
            matchedTitle = "Test",
            matchedArtist = "Artist",
            matchedDurationMs = null,
            confidence = 1f,
            allowsDownload = true,
            requiresLosslessOutput = false,
        )
        assertNull(encrypted)
    }

    @Test
    fun bitchordAuthManifestFlagIsDetected() {
        val json = """
            {
              "id": "gated.addon",
              "name": "Gated",
              "resources": ["search", "stream"],
              "bitchordAuth": true
            }
        """.trimIndent()
        val (manifest, _) = HttpAddonManifest.parse(json)!!
        assertTrue(manifest.requiresBitChordAuth)
        assertTrue(BitChordExclusiveAuthException().message!!.contains("BitChord"))
    }

    @Test
    fun manifestQualityPickIsPreservedWithoutDowngradingToHigh() {
        val json = """
            {
              "id": "confih.hires",
              "name": "Confih Hi-Res",
              "resources": ["search", "stream"],
              "settings": [
                {
                  "key": "quality",
                  "default": "LOSSLESS",
                  "options": [
                    { "value": "HI_RES_LOSSLESS", "label": "Hi-Res" },
                    { "value": "LOSSLESS", "label": "Lossless" },
                    { "value": "HIGH", "label": "High" },
                    { "value": "LOW", "label": "Low" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val (manifest, _) = HttpAddonManifest.parse(json)!!
        val client = HttpAddonClient(
            rawBaseUrl = "https://addon.example.com",
            moduleId = "http.confih",
            moduleName = "Confih Hi-Res",
            baseHttpClient = okhttp3.OkHttpClient(),
            initialManifest = manifest,
        )
        val pickedParams = kotlinx.coroutines.runBlocking {
            client.buildParams(
                tier = "HI_RES_LOSSLESS",
                stereoOnly = true,
                fieldValues = mapOf("quality" to "HI_RES_LOSSLESS"),
            )
        }
        assertEquals("HI_RES_LOSSLESS", pickedParams["quality"])

        val defaultParams = kotlinx.coroutines.runBlocking {
            client.buildParams(
                tier = "LOSSLESS",
                stereoOnly = true,
                fieldValues = emptyMap(),
            )
        }
        assertEquals("LOSSLESS", defaultParams["quality"])
    }

    @Test
    fun streamParserSupportsStreamUrlAliasAndSanitizedHeaders() {
        val client = HttpAddonClient(
            rawBaseUrl = "https://addon.example.com",
            moduleId = "http.test",
            moduleName = "Test Addon",
            baseHttpClient = okhttp3.OkHttpClient(),
        )
        val stream = client.toExternalAudioStream(
            response = HttpStreamResponse(
                streamUrl = "https://cdn.example.com/audio.flac",
                headers = mapOf(
                    "Referer" to "https://cdn.example.com/",
                    "Host" to "evil.example.com",
                ),
                format = "flac",
            ),
            matchedTitle = "Track",
            matchedArtist = "Artist",
            matchedDurationMs = null,
            confidence = 1f,
            allowsDownload = true,
            requiresLosslessOutput = false,
        )!!
        assertEquals("https://cdn.example.com/audio.flac", stream.url)
        assertEquals("FLAC", stream.codec)
        assertEquals("https://cdn.example.com/", stream.headers["Referer"])
        assertFalse("Host" in stream.headers)
    }

    @Test
    fun monochromeSearchSchemaAndFlacHeaderAreParsed() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
        val resp = json.decodeFromString(
            HttpSearchResponse.serializer(),
            """
            {
              "tracks": [
                {
                  "id": "154014286732070912",
                  "trackId": "154014286732070912",
                  "title": "Blinding Lights",
                  "artistNames": ["The Weeknd"],
                  "albumTitle": "After Hours",
                  "artwork": "https://tracks.monochrome.st/proxy/mi/cover.jpg",
                  "playable": true,
                  "duration": 200040,
                  "isrc": "USUG11904206"
                },
                {
                  "id": "999",
                  "title": "Blocked",
                  "artistNames": ["X"],
                  "playable": false
                }
              ]
            }
            """.trimIndent(),
        )
        assertEquals(2, resp.tracks.size)
        val first = resp.tracks[0]
        assertEquals("154014286732070912", first.resolvedId)
        assertEquals("The Weeknd", first.resolvedArtist)
        assertEquals("After Hours", first.resolvedAlbum)
        assertEquals("https://tracks.monochrome.st/proxy/mi/cover.jpg", first.artwork)
        assertEquals(200_040L, first.durationMs)
        assertTrue(first.isPlayable)
        assertFalse(resp.tracks[1].isPlayable)

        // Synthetic 26-byte fLaC header encoding 96000 Hz, 24-bit:
        // sampleRate = 96000 (0x17700) -> b[10]=0x17, b[11]=0x70, b[12] high4=0x0
        // bits = 24 -> bits-1 = 23 (0x17 = 0b10111) -> b[12] bit0 = 1, b[13] high4 = 0x7
        val flacBytes = ByteArray(26)
        flacBytes[0] = 'f'.code.toByte()
        flacBytes[1] = 'L'.code.toByte()
        flacBytes[2] = 'a'.code.toByte()
        flacBytes[3] = 'C'.code.toByte()
        flacBytes[18] = 0x17
        flacBytes[19] = 0x70
        flacBytes[20] = 0x01
        flacBytes[21] = 0x70
        val info = HttpAddonClient.parseFlacHeader(flacBytes)!!
        assertEquals(96_000, info.sampleRate)
        assertEquals(24, info.bitsPerSample)
        assertEquals("Hi-Res FLAC · 24-bit / 96 kHz", info.label)
        assertNull(HttpAddonClient.parseFlacHeader("<html>not flac</html>".toByteArray()))
    }
}
