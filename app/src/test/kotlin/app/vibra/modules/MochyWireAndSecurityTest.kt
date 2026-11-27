/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.mochy.MochyBridgeAdapter
import app.vibra.modules.mochy.MochyWire
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.SecretGuard
import com.mochyy.mochymusic.module.bridge.shared.BridgeReply
import com.mochyy.mochymusic.module.bridge.shared.HostBridge
import com.mochyy.mochymusic.module.bridge.shared.ModuleBridge
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.nio.file.Files

class MochyWireAndSecurityTest {

    @Test
    fun mochyWireParsesOpenedModuleAndResolveResult() {
        val openJson = """
            {
              "info": { "id": "qtide-tidal", "name": "Qtide — Tidal", "version": "1.4", "author": "geisselgottes" },
              "adds": ["AudioSource", "Look"],
              "servers": true,
              "items": false,
              "signIn": {
                "startUrl": "https://link.tidal.com",
                "origins": ["https://link.tidal.com", "https://login.tidal.com"],
                "sessionOrigins": ["https://api.tidal.com"],
                "desktopSite": false,
                "title": "Tidal",
                "subtitle": "Sign in"
              }
            }
        """.trimIndent()
        val opened = MochyWire.openedFrom(openJson)
        assertEquals("qtide-tidal", opened.info.id)
        assertEquals("Qtide — Tidal", opened.info.name)
        assertTrue(opened.serverList)
        assertFalse(opened.itemList)
        assertEquals("https://link.tidal.com", opened.signInSpec?.startUrl)

        val resolveJson = """
            {
              "found": {
                "url": "https://sp-ad-cf.audio.tidal.com/stream.mpd",
                "format": "Dash",
                "qualityLabel": "Hi-Res FLAC",
                "codec": "FLAC",
                "sampleRateHz": 96000,
                "matched": { "id": "1", "title": "Song", "artist": "Artist", "confidence": 0.98 }
              }
            }
        """.trimIndent()
        val res = MochyWire.resultFrom(MochyWire.parseJson(resolveJson), "qtide-tidal", "Qtide") { _, _ -> ByteArray(0) }
        assertTrue(res is ExternalResolveResult.Found)
        val stream = (res as ExternalResolveResult.Found).stream
        assertEquals(ExternalStreamFormat.DASH, stream.format)
        assertEquals(96_000, stream.sampleRateHz)

        val acct = MochyWire.accountFrom(MochyWire.parseJson("""{"state":"signedIn","text":"user@tidal"}"""))
        assertTrue(acct is ModuleHealth.Ok)
        assertEquals("user@tidal", (acct as ModuleHealth.Ok).detail)
    }

    @Test
    fun urlGuardBlocksPrivateAndLocalAddresses() {
        assertFalse(ModuleUrlGuard.isSafeRemoteUrl("http://127.0.0.1:8080/manifest.json"))
        assertFalse(ModuleUrlGuard.isSafeRemoteUrl("http://localhost/search"))
        assertFalse(ModuleUrlGuard.isSafeRemoteUrl("http://169.254.169.254/latest/meta-data/"))
        assertFalse(ModuleUrlGuard.isSafeRemoteUrl("http://10.0.0.1/manifest.json"))
        assertFalse(ModuleUrlGuard.isSafeRemoteUrl("file:///etc/passwd"))
        assertTrue(ModuleUrlGuard.isSafeRemoteUrl("https://losslessbridge.velixir.run/u/abc/manifest.json"))

        assertFalse(ModuleUrlGuard.isPublicAddress(InetAddress.getByName("100.64.0.1")))
        assertFalse(ModuleUrlGuard.isPublicAddress(InetAddress.getByName("192.168.1.10")))
        assertTrue(ModuleUrlGuard.isPublicAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test(expected = IOException::class)
    fun readCappedTerminatesAndThrowsWhenExceeded() {
        val boundedStream = ByteArrayInputStream(ByteArray(2048) { 1 })
        ModuleUrlGuard.readCapped(boundedStream, maxBytes = 1024)
    }

    @Test
    fun secretGuardBlocksCredentialProbesAndRedactsLogs() {
        assertTrue(SecretGuard.looksLikeSecretProbe("innerTubeCookie"))
        assertTrue(SecretGuard.looksLikeSecretProbe("sp_dc"))
        assertFalse(SecretGuard.looksLikeSecretProbe("tidal_refresh_token"))
        val redacted = SecretGuard.redact("GET https://host.test/u/mysecret123?token=abc")
        assertFalse("mysecret123" in redacted)
        assertFalse("=abc" in redacted)
    }

    @Test
    fun mochyBridgeAdapterInitializesInfoBeforeAttachCallsHostFolder() {
        val tempDir = Files.createTempDirectory("mochy-adapter-test").toFile()
        try {
            val opened = MochyWire.openedFrom(
                """
                {
                  "info": { "id": "qtide-tidal", "name": "Qtide — Tidal", "version": "1.4" },
                  "adds": ["AudioSource"]
                }
                """.trimIndent(),
            )
            val store = mutableMapOf<String, String>()
            var capturedFolder: String? = null
            var capturedValue: String? = null
            val fakeBridge = object : ModuleBridge {
                override fun open(entryClass: String): String = "{}"
                override fun attach(host: HostBridge) {
                    capturedFolder = host.folder()
                    host.log("attached")
                    host.set("k", "v")
                    capturedValue = host.get("k")
                }
                override fun ask(method: String, args: String): String = "{}"
                override fun start(id: Long, method: String, args: String, data: ByteArray?, reply: BridgeReply) = Unit
                override fun cancel(id: Long) = Unit
                override fun close() = Unit
            }
            val adapter = MochyBridgeAdapter(
                filesDir = tempDir,
                bridge = fakeBridge,
                opened = opened,
                capabilities = setOf(ModuleCapability.AUDIO_SOURCE),
                baseHttpClient = OkHttpClient(),
                vaultGet = { store[it] },
                vaultSet = { k, v -> if (v == null) store.remove(k) else store[k] = v },
            )
            val folderFile = File(capturedFolder!!)
            assertTrue(folderFile.isDirectory)
            assertEquals("qtide-tidal", folderFile.name)
            assertEquals("v", capturedValue)
            assertEquals("qtide-tidal", adapter.info.id)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
