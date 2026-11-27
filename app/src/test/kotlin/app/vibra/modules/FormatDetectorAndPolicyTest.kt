/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import app.vibra.modules.core.BlockedAudioFxSlot
import app.vibra.modules.core.BlockedUiExtensionSlot
import app.vibra.modules.core.CapabilityPolicy
import app.vibra.modules.core.FormatDetector
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleEcosystem
import app.vibra.modules.http.HttpAddonManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatDetectorAndPolicyTest {

    @Test
    fun pureUiLookModuleIsBlocked() {
        val json = """
            {
              "id": "custom-theme",
              "name": "Velvet Skin",
              "look": { "playerStyle": "IPOD" },
              "player": { "blocks": [] }
            }
        """.trimIndent()
        val (manifest, obj) = HttpAddonManifest.parse(json)!!
        val decision = CapabilityPolicy.inspectManifest(obj, emptySet())
        assertTrue(decision is CapabilityPolicy.PolicyDecision.BlockedUiOnly)

        val classified = FormatDetector.classifyHttpManifest("https://example.com", json)
        assertTrue(classified is FormatDetector.DetectionResult.BlockedUiOnly)
    }

    @Test
    fun hybridModuleKeepsAudioAndStripsUi() {
        val json = """
            {
              "id": "hybrid-tidal",
              "name": "Hybrid Tidal",
              "resources": ["search", "stream", "lyrics"],
              "look": { "playerStyle": "FLAGSHIP" },
              "glass": { "blur": 24 }
            }
        """.trimIndent()
        val classified = FormatDetector.classifyHttpManifest("https://tidal.example.com", json)
        assertTrue(classified is FormatDetector.DetectionResult.ReadyHttp)
        val ready = classified as FormatDetector.DetectionResult.ReadyHttp
        assertEquals(ModuleEcosystem.MOCHY_WEB, ready.ecosystem)
        assertTrue(ModuleCapability.AUDIO_SOURCE in ready.capabilities)
        assertTrue(ModuleCapability.LYRICS in ready.capabilities)
        assertFalse(ModuleCapability.UI_MODIFICATION in ready.capabilities)
        val stripped = requireNotNull(ready.strippedUi)
        assertTrue(stripped.hasLook)
        assertTrue(stripped.hasSkinManifest)
    }

    @Test
    fun audioFxOnlyModuleIsBlockedInV1() {
        val json = """
            {
              "id": "tube-eq",
              "name": "Tube EQ",
              "audio": { "script": "tube.eel" }
            }
        """.trimIndent()
        val (_, obj) = HttpAddonManifest.parse(json)!!
        val decision = CapabilityPolicy.inspectManifest(obj, setOf(ModuleCapability.AUDIO_PROCESSOR))
        assertTrue(decision is CapabilityPolicy.PolicyDecision.BlockedAudioFxOnly)
    }

    @Test
    fun bitChordAddonWithTokenPathPreservesIdAndDetectsCapabilities() {
        val json = """
            {
              "id": "app.bitchord.lossless-bridge",
              "name": "LosslessBridge",
              "version": "2.0.0",
              "resources": ["search", "stream"],
              "allowDownloads": 1,
              "checkValidLossless": 0
            }
        """.trimIndent()
        val classified = FormatDetector.classifyHttpManifest(
            "https://losslessbridge.velixir.run/u/secret-token-123",
            json,
        ) as FormatDetector.DetectionResult.ReadyHttp
        assertEquals(ModuleEcosystem.BITCHORD_ADDON, classified.ecosystem)
        assertEquals("http.app.bitchord.lossless-bridge", classified.id)
        assertNull(classified.strippedUi)
        assertFalse(classified.bitchordAuthRequired)
        assertTrue(classified.manifest.downloadsAllowed)
        assertFalse(classified.manifest.requiresLosslessOutput)
    }

    @Test
    fun futureSlotsRemainDisabledByDefault() {
        assertFalse(BlockedUiExtensionSlot().isEnabled)
        assertFalse(BlockedAudioFxSlot().isEnabled)
    }
}
