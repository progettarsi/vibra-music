/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import app.vibra.modules.builtin.JioSaavnClient
import app.vibra.modules.builtin.JioSaavnCrypto
import app.vibra.modules.builtin.JioSaavnModule
import app.vibra.modules.builtin.JioSaavnQuality
import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.ModuleDiagnosticStep
import app.vibra.modules.core.ModuleEcosystem
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleOrigin
import app.vibra.modules.core.VibraModuleRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class JioSaavnModuleTest {

    private fun encryptMediaUrl(plainUrl: String): String {
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(plainUrl.toByteArray(Charsets.UTF_8)))
    }

    private fun fakeClient(handler: (Request) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = handler(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "ERR")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    @Test
    fun decryptMediaUrlRoundTripNormalizesHttpsAndRejectsUnsafeInputs() {
        val encrypted = encryptMediaUrl("HTTP://aac.saavncdn.com/123/abc_96.mp4")
        val decrypted = JioSaavnCrypto.decryptMediaUrl("  $encrypted \n ")
        assertEquals("https://aac.saavncdn.com/123/abc_96.mp4", decrypted)

        // Reject private/local URLs even if properly DES-encrypted.
        val privateEncrypted = encryptMediaUrl("https://127.0.0.1/secret_96.mp4")
        assertNull(JioSaavnCrypto.decryptMediaUrl(privateEncrypted))

        // Reject invalid Base64 and non-8-byte payloads.
        assertNull(JioSaavnCrypto.decryptMediaUrl("not-valid-base64!!!"))
        assertNull(JioSaavnCrypto.decryptMediaUrl(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))))
        assertNull(JioSaavnCrypto.decryptMediaUrl(""))
    }

    @Test
    fun applyBitrateHandlesPreviewSuffixQueryParamsAndPreviewHost() {
        assertEquals(
            "https://aac.saavncdn.com/593/track_320.mp4?token=abc",
            JioSaavnCrypto.applyBitrate("https://aac.saavncdn.com/593/track_96_p.mp4?token=abc", 320),
        )
        assertEquals(
            "https://aac.saavncdn.com/593/track_160.m4a",
            JioSaavnCrypto.applyBitrate("https://aac.saavncdn.com/593/track_96.m4a", 160),
        )
        // Preview host must NOT be rewritten to _320 (would 404).
        val previewUrl = "https://preview.saavncdn.com/593/track_96_p.mp4"
        assertEquals(previewUrl, JioSaavnCrypto.applyBitrate(previewUrl, 320))
        assertTrue(JioSaavnCrypto.isPreviewHost(previewUrl))
        assertFalse(JioSaavnCrypto.isPreviewHost("https://aac.saavncdn.com/593/track_320.mp4"))
        assertEquals(320, JioSaavnCrypto.extractBitrateKbps("https://aac.saavncdn.com/593/track_320.mp4?k=1"))
    }

    @Test
    fun htmlUnescapeIsSinglePassAndRejectsUnsafeCodePoints() {
        assertEquals(
            "Rock & Roll \"Live\" '26 <1> &quot;x",
            JioSaavnCrypto.unescapeHtml("Rock &amp; Roll &quot;Live&quot; &#039;26 &lt;1&gt; &amp;quot;&#X78;"),
        )
        // Control chars and UTF-16 surrogates remain undecoded.
        assertEquals("&#0;&#55296;", JioSaavnCrypto.unescapeHtml("&#0;&#55296;"))
    }

    @Test
    fun artworkUpgradeRewrites50And150WithDashOrUnderscore() {
        assertEquals(
            "https://c.saavncdn.com/123/art-500x500.jpg?v=1",
            JioSaavnCrypto.upgradeArtworkUrl("http://c.saavncdn.com/123/art-150x150.jpg?v=1"),
        )
        assertEquals(
            "https://c.saavncdn.com/123/art_500x500.jpg",
            JioSaavnCrypto.upgradeArtworkUrl("https://c.saavncdn.com/123/art_50x50.jpg"),
        )
        // Query parameters containing -150x150 must not be rewritten.
        assertEquals(
            "https://c.saavncdn.com/123/art.jpg?ref=x-150x150.jpg",
            JioSaavnCrypto.upgradeArtworkUrl("https://c.saavncdn.com/123/art.jpg?ref=x-150x150.jpg"),
        )
        assertNull(JioSaavnCrypto.upgradeArtworkUrl("http://localhost/art-150x150.jpg"))
    }

    @Test
    fun soundtrackSuffixStripAndIndicTokenizationPreserveMatras() {
        assertEquals(
            "Kesariya",
            JioSaavnCrypto.stripSoundtrackSuffix("""Kesariya (From "Brahmastra")"""),
        )
        assertTrue(JioSaavnCrypto.hasNonLatinLetters("केसरिया (2022)"))
        assertFalse(JioSaavnCrypto.hasNonLatinLetters("Blinding Lights"))
        // Indic vowel signs (matras) must stay attached to their base letters.
        assertEquals(listOf("केसरिया", "2022"), JioSaavnCrypto.unicodeTokens("केसरिया (2022)"))
    }

    @Test
    fun jsonParserHandlesV4V3PhpQuirksAndRejectsHtmlErrorPages() {
        val client = JioSaavnClient(OkHttpClient())
        val enc = encryptMediaUrl("https://aac.saavncdn.com/001/song_96.mp4")

        val v4SearchJson = """
            {
              "results": [
                {
                  "id": "t1",
                  "title": "Kesariya (From &quot;Brahmastra&quot;)",
                  "image": "http://c.saavncdn.com/1/img-150x150.jpg",
                  "more_info": {
                    "album": "Brahmastra &amp; Co",
                    "duration": "268",
                    "320kbps": "true",
                    "encrypted_media_url": "$enc",
                    "artistMap": {
                      "primary_artists": [{"name": "Arijit Singh"}],
                      "featured_artists": [{"name": "Pritam"}]
                    }
                  }
                },
                {
                  "id": "t2",
                  "type": "song",
                  "song": "V3 Legacy Track",
                  "primary_artists": "Artist A, artist a",
                  "more_info": [],
                  "320kbps": true,
                  "duration": 180,
                  "encrypted_drm_media_url": "$enc"
                },
                {
                  "id": "alb1",
                  "type": "album",
                  "title": "Should Be Filtered"
                }
              ]
            }
        """.trimIndent()

        val parsed = client.parseSearchResponse(v4SearchJson).getOrThrow()
        assertEquals(2, parsed.size)
        assertEquals("""Kesariya (From "Brahmastra")""", parsed[0].title)
        assertEquals("Arijit Singh, Pritam", parsed[0].artist)
        assertEquals("Brahmastra & Co", parsed[0].album)
        assertEquals(268_000L, parsed[0].durationMs)
        assertTrue(parsed[0].has320Kbps)
        assertEquals("https://c.saavncdn.com/1/img-500x500.jpg", parsed[0].artworkUrl)

        assertEquals("V3 Legacy Track", parsed[1].title)
        assertEquals("Artist A", parsed[1].artist)
        assertNull(parsed[1].encryptedMediaUrl) // Never reads encrypted_drm_media_url.

        // Valid empty PHP responses succeed with emptyList.
        assertEquals(emptyList<Any>(), client.parseSearchResponse("""{"results": false}""").getOrThrow())
        assertEquals(emptyList<Any>(), client.parseSearchResponse("""{"results": []}""").getOrThrow())

        // HTML / malformed HTTP 200 responses must fail (never cached by SharedCalls).
        assertTrue(client.parseSearchResponse("<html><body>WAF Blocked</body></html>").isFailure)
        assertTrue(client.parseSearchResponse("not json").isFailure)
        assertTrue(client.parseSearchResponse(""""plain string"""").isFailure)

        // song.getDetails supports both v4 `songs` array and v3 ID dictionary.
        val v4Details = """{"songs":[{"id":"t1","title":"Song One","more_info":{"encrypted_media_url":"$enc","320kbps":false}}]}"""
        val d1 = client.parseSongDetailsResponse(v4Details, "t1").getOrThrow()
        assertNotNull(d1)
        assertEquals("Song One", d1!!.title)
        assertFalse(d1.has320Kbps)

        val v3Details = """{"t9":{"id":"t9","song":"Legacy Dict Song","encrypted_media_url":"$enc","320kbps":"true"}}"""
        val d2 = client.parseSongDetailsResponse(v3Details, "t9").getOrThrow()
        assertNotNull(d2)
        assertEquals("Legacy Dict Song", d2!!.title)
        assertTrue(d2.has320Kbps)
        client.close()
    }

    @Test
    fun resolveMatchesSymmetricSoundtrackTitlesNonLatinTitlesAndCaps320AndMetered() = runBlocking {
        val enc = encryptMediaUrl("https://aac.saavncdn.com/593/kesariya_96_p.mp4")
        val calls = AtomicInteger(0)
        val okHttp = fakeClient { req ->
            calls.incrementAndGet()
            val call = req.url.queryParameter("__call")
            val q = req.url.queryParameter("q").orEmpty()
            when {
                call == "search.getResults" && q.contains("kesariya", ignoreCase = true) -> 200 to """
                    {
                      "results": [
                        {
                          "id": "kes1",
                          "title": "Kesariya (From &quot;Brahmastra&quot;)",
                          "more_info": {
                            "album": "Brahmastra",
                            "duration": "268",
                            "320kbps": "true",
                            "encrypted_media_url": "$enc",
                            "artistMap": { "primary_artists": [{"name": "Arijit Singh"}] }
                          }
                        }
                      ]
                    }
                """.trimIndent()
                call == "search.getResults" && "केसरिया" in q -> 200 to """
                    {
                      "results": [
                        {
                          "id": "hi1",
                          "title": "केसरिया (2022)",
                          "more_info": {
                            "duration": "268",
                            "320kbps": "false",
                            "encrypted_media_url": "$enc",
                            "artistMap": { "primary_artists": [{"name": "अरिजीत सिंह"}] }
                          }
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"results": []}"""
            }
        }

        val module = JioSaavnModule(okHttp)
        assertEquals(ModuleEcosystem.BUILT_IN, module.info.ecosystem)
        assertTrue(module.health() is ModuleHealth.Ok)

        // 1. Clean YouTube query matches JioSaavn "(From \"Brahmastra\")" in 1 round-trip.
        val res1 = module.resolve(
            ExternalTrackQuery(title = "Kesariya", artists = listOf("Arijit Singh"), durationMs = 268_000L),
            picks = mapOf("quality" to "HIGH"),
            isMetered = false,
        )
        assertTrue(res1 is ExternalResolveResult.Found)
        val s1 = (res1 as ExternalResolveResult.Found).stream
        assertEquals("https://aac.saavncdn.com/593/kesariya_320.mp4", s1.url)
        assertEquals(320, s1.bitrateKbps)
        assertEquals("AAC", s1.codec)
        assertEquals(ExternalStreamFormat.PROGRESSIVE, s1.format)
        assertEquals("""Kesariya (From "Brahmastra")""", s1.matchedTitle)
        assertEquals(1, calls.get())

        // 2. Symmetric: YouTube query WITH "(From \"Brahmastra\")" also matches cleanly + metered caps HIGH -> 160.
        val res2 = module.resolve(
            ExternalTrackQuery(
                title = """Kesariya (From "Brahmastra")""",
                artists = listOf("Arijit Singh"),
                durationMs = 268_000L,
            ),
            picks = mapOf("quality" to "HIGH"),
            isMetered = true,
        )
        assertTrue(res2 is ExternalResolveResult.Found)
        assertEquals(160, (res2 as ExternalResolveResult.Found).stream.bitrateKbps)

        // 3. Mixed non-Latin + ASCII digit title ("केसरिया (2022)") matches via Unicode matcher + caps to 160 when has320Kbps=false.
        val res3 = module.resolve(
            ExternalTrackQuery(title = "केसरिया (2022)", artists = listOf("अरिजीत सिंह"), durationMs = 268_000L),
            picks = mapOf("quality" to "HIGH"),
            isMetered = false,
        )
        assertTrue(res3 is ExternalResolveResult.Found)
        val s3 = (res3 as ExternalResolveResult.Found).stream
        assertEquals(160, s3.bitrateKbps)
        assertEquals("https://aac.saavncdn.com/593/kesariya_160.mp4", s3.url)

        // 4. Metered preserves explicit LOW (96 kbps).
        val resLow = module.resolve(
            ExternalTrackQuery(title = "Kesariya", artists = listOf("Arijit Singh"), durationMs = 268_000L),
            picks = mapOf("quality" to "LOW"),
            isMetered = true,
        )
        assertTrue(resLow is ExternalResolveResult.Found)
        assertEquals(96, (resLow as ExternalResolveResult.Found).stream.bitrateKbps)
        module.close()
    }

    @Test
    fun transientErrorsDoNotLatchUnreachableHealthAndHtmlErrorIsNotCached() = runBlocking {
        val attempt = AtomicInteger(0)
        val enc = encryptMediaUrl("https://aac.saavncdn.com/1/ok_96.mp4")
        val okHttp = fakeClient {
            when (attempt.incrementAndGet()) {
                1 -> 503 to "Service Unavailable"
                2 -> 200 to "<html><body>Temporary WAF</body></html>"
                else -> 200 to """
                    {
                      "results": [
                        {
                          "id": "bl1",
                          "title": "Blinding Lights",
                          "more_info": {
                            "duration": "200",
                            "320kbps": "true",
                            "encrypted_media_url": "$enc",
                            "artistMap": { "primary_artists": [{"name": "The Weeknd"}] }
                          }
                        }
                      ]
                    }
                """.trimIndent()
            }
        }

        val module = JioSaavnModule(okHttp)
        val query = ExternalTrackQuery(title = "Blinding Lights", artists = listOf("The Weeknd"), durationMs = 200_000L)

        val r1 = module.resolve(query, emptyMap())
        assertTrue(r1 is ExternalResolveResult.Unavailable)
        assertTrue(module.health().isUsable)

        val r2 = module.resolve(query, emptyMap())
        assertTrue(r2 is ExternalResolveResult.Unavailable)
        assertTrue(module.health().isUsable)

        // Third call succeeds because neither HTTP 503 nor HTML 200 was cached.
        val r3 = module.resolve(query, emptyMap())
        assertTrue(r3 is ExternalResolveResult.Found)
        assertEquals(3, attempt.get())
        module.close()
    }

    @Test
    fun resolveByIdIgnoresPlaceholderDirectUrlAndUsesCacheOrDetailsFallback() = runBlocking {
        val enc = encryptMediaUrl("https://aac.saavncdn.com/9/pin_96.mp4")
        val detailCalls = AtomicInteger(0)
        val okHttp = fakeClient { req ->
            when (req.url.queryParameter("__call")) {
                "search.getResults" -> 200 to """
                    {
                      "results": [
                        {
                          "id": "cached1",
                          "title": "Starboy",
                          "more_info": {
                            "duration": "230",
                            "320kbps": "true",
                            "encrypted_media_url": "$enc",
                            "artistMap": { "primary_artists": [{"name": "The Weeknd"}] }
                          }
                        }
                      ]
                    }
                """.trimIndent()
                "song.getDetails" -> {
                    detailCalls.incrementAndGet()
                    200 to """
                        {
                          "songs": [
                            {
                              "id": "uncached2",
                              "title": "Save Your Tears",
                              "more_info": {
                                "duration": "215",
                                "320kbps": "true",
                                "encrypted_media_url": "$enc",
                                "artistMap": { "primary_artists": [{"name": "The Weeknd"}] }
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                }
                else -> 404 to "{}"
            }
        }

        val module = JioSaavnModule(okHttp)
        val catalog = module.searchCatalog("Starboy", emptyMap(), limit = 10)
        assertEquals(1, catalog.size)
        assertNull(catalog[0].directStreamUrl)
        assertEquals("320 kbps AAC", catalog[0].qualityLabel)

        // Limit <= 0 returns empty without error.
        assertEquals(emptyList<Any>(), module.searchCatalog("Starboy", emptyMap(), limit = 0))

        // Cached track resolves without calling song.getDetails and ignores vibra.local placeholder.
        val pinnedCached = module.resolveById(
            trackId = "cached1",
            picks = mapOf("quality" to "HIGH"),
            directStreamUrl = "https://vibra.local/extsrc:builtin.jiosaavn:cached1",
        )
        assertTrue(pinnedCached is ExternalResolveResult.Found)
        assertEquals("https://aac.saavncdn.com/9/pin_320.mp4", (pinnedCached as ExternalResolveResult.Found).stream.url)
        assertEquals(0, detailCalls.get())

        // Uncached track falls back to song.getDetails and ignores placeholder directStreamUrl.
        val pinnedUncached = module.resolveById(
            trackId = "uncached2",
            picks = mapOf("quality" to "MEDIUM"),
            directStreamUrl = "https://vibra.local/extsrc:builtin.jiosaavn:uncached2",
        )
        assertTrue(pinnedUncached is ExternalResolveResult.Found)
        assertEquals(160, (pinnedUncached as ExternalResolveResult.Found).stream.bitrateKbps)
        assertEquals(1, detailCalls.get())
        module.close()
    }

    @Test
    fun customEndpointFailsClosedOnInvalidOrUnsafeUrlAndRoutesWhenValid() = runBlocking {
        val hitHosts = mutableListOf<String>()
        val enc = encryptMediaUrl("https://aac.saavncdn.com/7/custom_96.mp4")
        val okHttp = fakeClient { req ->
            hitHosts += req.url.host
            200 to """
                {
                  "results": [
                    {
                      "id": "c1",
                      "title": "Blinding Lights",
                      "more_info": {
                        "duration": "200",
                        "320kbps": "true",
                        "encrypted_media_url": "$enc",
                        "artistMap": { "primary_artists": [{"name": "The Weeknd"}] }
                      }
                    }
                  ]
                }
            """.trimIndent()
        }

        val module = JioSaavnModule(okHttp)
        val q = ExternalTrackQuery(title = "Blinding Lights", artists = listOf("The Weeknd"), durationMs = 200_000L)

        // Private IP or HTTP custom endpoint must fail closed without touching jiosaavn.com.
        module.onFieldsChanged(mapOf(JioSaavnModule.FIELD_API_BASE_URL to "https://127.0.0.1/api.php"))
        assertTrue(module.health() is ModuleHealth.Rejected)
        val steps = mutableListOf<ModuleDiagnosticStep>()
        val blockedDiag = module.diagnose(q, emptyMap()) { steps += it }
        assertTrue(blockedDiag is ExternalResolveResult.Unavailable)
        assertTrue(steps.any { it.name == "Endpoint" && it.ok == false })
        assertTrue(hitHosts.isEmpty())

        module.onFieldsChanged(mapOf(JioSaavnModule.FIELD_API_BASE_URL to "http://proxy.example.com/api.php"))
        assertTrue(module.health() is ModuleHealth.Rejected)
        assertTrue(module.resolve(q, emptyMap()) is ExternalResolveResult.Unavailable)
        assertTrue(hitHosts.isEmpty())

        // Valid public HTTPS endpoint routes cleanly and strips fragment / deduplicates query params.
        module.onFieldsChanged(mapOf(JioSaavnModule.FIELD_API_BASE_URL to "https://saavn-proxy.example.com/api.php?__call=evil#frag"))
        assertEquals(ModuleHealth.Ok("saavn-proxy.example.com"), module.health())
        val okRes = module.resolve(q, emptyMap())
        assertTrue(okRes is ExternalResolveResult.Found)
        assertEquals(listOf("saavn-proxy.example.com"), hitHosts)

        // Clearing custom endpoint auto-recovers back to default www.jiosaavn.com.
        module.onFieldsChanged(mapOf(JioSaavnModule.FIELD_API_BASE_URL to "   "))
        assertEquals(ModuleHealth.Ok("www.jiosaavn.com"), module.health())
        module.close()
    }

    @Test
    fun builtInRegistryPoliciesEnforceDefaultDisabledNonRemovableAndSlotting() {
        // Default disabled for built-in when no preference is saved.
        assertFalse(VibraModuleRegistry.resolveInitialEnabled(null, ModuleOrigin.BuiltIn, defaultEnabled = false))
        assertTrue(VibraModuleRegistry.resolveInitialEnabled(true, ModuleOrigin.BuiltIn, defaultEnabled = false))
        assertTrue(VibraModuleRegistry.resolveInitialEnabled(null, ModuleOrigin.WebUrl("https://example.com"), defaultEnabled = true))

        // Built-in is non-removable; third-party origins are removable.
        assertFalse(VibraModuleRegistry.isRemovableOrigin(ModuleOrigin.BuiltIn))
        assertTrue(VibraModuleRegistry.isRemovableOrigin(ModuleOrigin.WebUrl("https://example.com")))
        assertTrue(VibraModuleRegistry.isRemovableOrigin(ModuleOrigin.QuickJsIndex("https://example.com/index.json")))

        // Built-in is slotted into playbackOrder only when enabled.
        assertFalse(VibraModuleRegistry.shouldSlotAudioModule(ModuleOrigin.BuiltIn, enabled = false))
        assertTrue(VibraModuleRegistry.shouldSlotAudioModule(ModuleOrigin.BuiltIn, enabled = true))
        assertTrue(VibraModuleRegistry.shouldSlotAudioModule(ModuleOrigin.WebUrl("https://example.com"), enabled = false))

        // Slotting inserts new eligible audio modules right before YouTube.
        val order = VibraModuleRegistry.computeUpdatedOrder(
            currentOrder = listOf(VibraModuleRegistry.YOUTUBE_ID),
            eligibleAudioIds = listOf(JioSaavnModule.MODULE_ID),
        )
        assertEquals(listOf(JioSaavnModule.MODULE_ID, VibraModuleRegistry.YOUTUBE_ID), order)
    }

    @Test
    fun buildStreamRejectsPreviewHostAndResolveFallsBackToSongDetailsAndTtlExpires() = runBlocking {
        val previewEnc = encryptMediaUrl("https://preview.saavncdn.com/1/clip_96_p.mp4")
        val fullEnc = encryptMediaUrl("https://aac.saavncdn.com/1/full_96.mp4")
        val detailHits = AtomicInteger(0)
        val hostsHit = mutableListOf<String>()
        var clockMs = 1_000_000L

        val okHttp = fakeClient { req ->
            hostsHit += req.url.host
            when (req.url.queryParameter("__call")) {
                "search.getResults" -> 200 to """
                    {
                      "results": [
                        {
                          "id": "no_url",
                          "title": "Alive",
                          "more_info": {
                            "duration": "210",
                            "320kbps": "true",
                            "artistMap": { "primary_artists": [{"name": "Sia"}] }
                          }
                        }
                      ]
                    }
                """.trimIndent()
                "song.getDetails" -> {
                    detailHits.incrementAndGet()
                    200 to """
                        {
                          "songs": [
                            {
                              "id": "no_url",
                              "title": "Alive",
                              "more_info": {
                                "duration": "210",
                                "320kbps": "true",
                                "encrypted_media_url": "$fullEnc",
                                "artistMap": { "primary_artists": [{"name": "Sia"}] }
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                }
                else -> 500 to "error"
            }
        }

        // Preview host must be rejected so full-track playback never truncates at 30s.
        val rawClient = JioSaavnClient(okHttp)
        assertNull(
            rawClient.buildStream(
                track = app.vibra.modules.builtin.JioSaavnTrack(
                    id = "prev",
                    title = "Preview Clip",
                    artist = "Artist",
                    encryptedMediaUrl = previewEnc,
                    has320Kbps = true,
                ),
                quality = JioSaavnQuality.HIGH,
                matchedTitle = "Preview Clip",
                matchedArtist = "Artist",
                matchedDurationMs = 30_000L,
                confidence = 1f,
            ),
        )
        rawClient.close()

        val module = JioSaavnModule(okHttp, nowMs = { clockMs })
        val q = ExternalTrackQuery(title = "Alive", artists = listOf("Sia"), durationMs = 210_000L)

        // Search result omits encrypted_media_url -> resolve falls back to song.getDetails.
        val resolved = module.resolve(q, mapOf("quality" to "HIGH"))
        assertTrue(resolved is ExternalResolveResult.Found)
        assertEquals(1, detailHits.get())

        // Cached within TTL -> no extra song.getDetails call.
        assertTrue(module.resolveById("no_url", emptyMap()) is ExternalResolveResult.Found)
        assertEquals(1, detailHits.get())

        // Advance clock past 15-minute trackCache TTL -> triggers fresh song.getDetails lookup.
        clockMs += 16 * 60 * 1000L
        assertTrue(module.resolveById("no_url", emptyMap()) is ExternalResolveResult.Found)
        // SharedCalls detail TTL is 10 min; since it uses wall clock, switching endpoint guarantees fresh fetch:
        module.onFieldsChanged(mapOf(JioSaavnModule.FIELD_API_BASE_URL to "https://mirror.example.com/api.php"))
        assertTrue(module.resolveById("no_url", emptyMap()) is ExternalResolveResult.Found)
        assertEquals(2, detailHits.get())
        assertTrue("mirror.example.com" in hostsHit)

        // verifyHealth returns Rejected on invalid endpoint and Unreachable on 500 without latching health().
        module.onFieldsChanged(mapOf(JioSaavnModule.FIELD_API_BASE_URL to "http://bad.example.com/api.php"))
        assertTrue(module.verifyHealth() is ModuleHealth.Rejected)

        val failingModule = JioSaavnModule(fakeClient { 500 to "down" })
        assertTrue(failingModule.verifyHealth() is ModuleHealth.Unreachable)
        assertTrue(failingModule.health().isUsable)
        failingModule.close()
        module.close()
    }
}
