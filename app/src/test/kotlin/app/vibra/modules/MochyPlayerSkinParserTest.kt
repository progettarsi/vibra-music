/*
 * Vibra (2026) — deterministic JVM unit tests for declarative Mochy player skin parsing and security caps.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import app.vibra.modules.mochy.MochyGitHubResolver
import app.vibra.modules.mochy.MochyPlayerSkinParser
import app.vibra.ui.player.MiniPlayerArtworkStyle
import app.vibra.ui.player.PlayerPlayButtonStyle
import app.vibra.ui.player.PlayerSeekBarStyle
import app.vibra.ui.player.PlayerStyleSpec
import app.vibra.ui.player.PlayerTransportButtonStyle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MochyPlayerSkinParserTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun obj(raw: String): JsonObject = json.parseToJsonElement(raw) as JsonObject

    @Test
    fun `parses single player manifest with pill progress, plain controls, and accent color`() {
        val raw =
            """
            {
              "id": "velvet.minimal",
              "name": "Velvet Minimal",
              "look": { "accentColor": "#FF6B35" },
              "mini": { "shape": "circle", "spin": false },
              "player": {
                "name": "Velvet Clean",
                "blocks": [
                  { "type": "cover", "shape": "circle" },
                  { "type": "progress", "style": "pill" },
                  { "type": "controls", "style": "plain" }
                ]
              }
            }
            """.trimIndent()

        val result = MochyPlayerSkinParser.parse("velvet.minimal", "Velvet Minimal", "Alex", obj(raw))
        assertTrue(result.hasValidSkins)
        assertEquals(1, result.skins.size)
        assertEquals(0, result.rejectedSurfaceCount)

        val skin = result.skins.single()
        assertEquals("mochy:velvet.minimal:velvet-clean", skin.id)
        assertEquals("Velvet Clean", skin.displayName)
        assertEquals(PlayerSeekBarStyle.APPLE_LINE, skin.seekBarStyle)
        assertEquals(PlayerPlayButtonStyle.PLAIN_GLYPH, skin.playButtonStyle)
        assertEquals(PlayerTransportButtonStyle.PLAIN_GLYPH, skin.transportButtonStyle)
        assertEquals(MiniPlayerArtworkStyle.CIRCLE_STATIC, skin.miniPlayerArtworkStyle)
        assertEquals(0xFFFF6B35L, skin.fixedAccentColorArgb)
        assertFalse(skin.usesPlaybackSpin)
        assertTrue(skin.isExternalSkin)
    }

    @Test
    fun `parses multi players array, deduplicates ids, and caps at MAX_SKINS_PER_MODULE`() {
        val entries =
            (1..16).joinToString(",") { idx ->
                val id = if (idx == 2) "dup" else if (idx == 3) "dup" else "skin_$idx"
                """{"id":"$id","name":"Skin $idx","blocks":[{"type":"progress","style":"line"},{"type":"play","shape":"circle","accent":true}]}"""
            }
        val raw = """{"id":"pack","name":"Big Pack","players":[$entries]}"""

        val result = MochyPlayerSkinParser.parse("pack", "Big Pack", null, obj(raw))
        assertEquals(MochyPlayerSkinParser.MAX_SKINS_PER_MODULE, result.skins.size)
        assertEquals(result.skins.map { it.id }.distinct().size, result.skins.size)
        assertEquals(PlayerSeekBarStyle.SLIM_LINE, result.skins.first().seekBarStyle)
        assertEquals(PlayerPlayButtonStyle.CIRCLE_ACCENT, result.skins.first().playButtonStyle)
    }

    @Test
    fun `rejects surface framebuffer blocks while allowing safe sibling players`() {
        val raw =
            """
            {
              "id": "mixed",
              "name": "Mixed Pack",
              "players": [
                {
                  "id": "unsafe-fb",
                  "name": "Unsafe Surface",
                  "blocks": [
                    { "type": "stack", "blocks": [ { "type": "surface", "view": "canvas" } ] }
                  ]
                },
                {
                  "id": "safe-slim",
                  "name": "Safe Slim",
                  "blocks": [
                    { "type": "progress", "style": "slim" },
                    { "type": "play", "shape": "circle" }
                  ]
                }
              ]
            }
            """.trimIndent()

        val result = MochyPlayerSkinParser.parse("mixed", "Mixed Pack", null, obj(raw))
        assertEquals(1, result.rejectedSurfaceCount)
        assertTrue("surface" in result.ignoredFeatures)
        assertEquals(1, result.skins.size)
        assertEquals("mochy:mixed:safe-slim", result.skins.single().id)
    }

    @Test
    fun `records ignored global UI features while supporting font, shader, and path natively`() {
        val raw =
            """
            {
              "id": "heavy-mod",
              "name": "Heavy Mod",
              "font": { "family": "custom.ttf" },
              "pages": { "home": {} },
              "appBackground": { "color": "#000000" },
              "player": {
                "background": { "type": "shader", "file": "fx.agsl" },
                "blocks": [
                  { "type": "path", "d": "M0 0 L10 10" },
                  { "type": "progress", "style": "wavy" },
                  { "type": "play", "shape": "cookie" }
                ]
              }
            }
            """.trimIndent()

        val result = MochyPlayerSkinParser.parse("heavy-mod", "Heavy Mod", null, obj(raw))
        assertEquals(1, result.skins.size)
        assertTrue("pages" in result.ignoredFeatures)
        assertTrue("appBackground" in result.ignoredFeatures)
        assertFalse("font" in result.ignoredFeatures)
        assertFalse("shader" in result.ignoredFeatures)
        assertFalse("path" in result.ignoredFeatures)
        assertTrue(result.skins.single().hasDslLayout)
        assertEquals(PlayerSeekBarStyle.WAVY_VIBRA, result.skins.single().seekBarStyle)
        assertEquals(PlayerPlayButtonStyle.COOKIE_ACCENT, result.skins.single().playButtonStyle)
        assertTrue(result.skins.single().usesPlaybackSpin)
    }

    @Test
    fun `rejects oversized manifest before traversal`() {
        val raw = """{"id":"ok","player":{"blocks":[{"type":"progress","style":"line"}]}}"""
        val result =
            MochyPlayerSkinParser.parse(
                moduleId = "ok",
                moduleName = "OK",
                author = null,
                root = obj(raw),
                rawByteSize = MochyPlayerSkinParser.MAX_MANIFEST_BYTES + 1,
            )
        assertFalse(result.hasValidSkins)
        assertTrue("oversized" in result.ignoredFeatures)
    }

    @Test
    fun `respects block nesting depth cap fail-closed against DoS and hidden surface`() {
        // Nest a progress block deeper than MAX_BLOCK_DEPTH (12).
        var inner = """{"type":"progress","style":"line"}"""
        repeat(MochyPlayerSkinParser.MAX_BLOCK_DEPTH + 3) {
            inner = """{"type":"box","blocks":[$inner]}"""
        }
        val raw = """{"id":"deep","player":{"blocks":[$inner]}}"""
        val result = MochyPlayerSkinParser.parse("deep", "Deep", null, obj(raw))
        assertFalse(result.hasValidSkins)

        // Even if a valid progress block appears BEFORE an unknown container or deeply nested surface,
        // parser fails closed and never emits a skin.
        val unknownContainerSurface =
            """
            {
              "id": "sneaky",
              "player": {
                "blocks": [
                  { "type": "progress", "style": "line" },
                  { "type": "custom_wrapper", "blocks": [ { "type": "surface", "view": "native" } ] }
                ]
              }
            }
            """.trimIndent()
        val sneakyResult = MochyPlayerSkinParser.parse("sneaky", "Sneaky", null, obj(unknownContainerSurface))
        assertFalse(sneakyResult.hasValidSkins)
        assertEquals(1, sneakyResult.rejectedSurfaceCount)

        // Leading valid progress + spacer flood exceeding MAX_VISITED_NODES must fail closed.
        val flood = (1..(MochyPlayerSkinParser.MAX_VISITED_NODES + 50)).joinToString(",") { """{"type":"space"}""" }
        val floodRaw = """{"id":"flood","player":{"blocks":[{"type":"progress","style":"line"},$flood,{"type":"surface"}]}}"""
        val floodResult = MochyPlayerSkinParser.parse("flood", "Flood", null, obj(floodRaw))
        assertFalse(floodResult.hasValidSkins)
        assertTrue("truncated" in floodResult.ignoredFeatures)
    }

    @Test
    fun `disambiguates colliding skin names instead of dropping siblings`() {
        val raw =
            """
            {
              "id": "pack",
              "players": [
                { "name": "Clean!", "blocks": [ { "type": "progress", "style": "line" } ] },
                { "name": "Clean?", "blocks": [ { "type": "progress", "style": "pill" } ] }
              ]
            }
            """.trimIndent()
        val result = MochyPlayerSkinParser.parse("pack", "Pack", null, obj(raw))
        assertEquals(2, result.skins.size)
        assertEquals("mochy:pack:clean", result.skins[0].id)
        assertEquals("mochy:pack:clean-2", result.skins[1].id)
    }

    @Test
    fun `sanitizes GitHub release asset filenames against path traversal`() {
        assertEquals("evil.zip", MochyGitHubResolver.sanitizeAssetFileName("../../evil.zip"))
        assertEquals("skin.zip", MochyGitHubResolver.sanitizeAssetFileName("foo\\bar\\skin.zip"))
        assertEquals("module.mochyymodule.zip", MochyGitHubResolver.sanitizeAssetFileName(".."))
        assertEquals("m0ch-Y_v1.1.zip", MochyGitHubResolver.sanitizeAssetFileName("m0ch-Y_v1.1.zip"))
    }

    @Test
    fun `bounds deeply nested background arrays against StackOverflowError`() {
        val depth = 500
        val nestedBg = "[".repeat(depth) + """{"type":"shader","file":"fx.agsl"}""" + "]".repeat(depth)
        val raw = """{"id":"nested-bg","player":{"background":$nestedBg,"blocks":[{"type":"progress","style":"line"}]}}"""
        val result = MochyPlayerSkinParser.parse("nested-bg", "Nested BG", null, obj(raw))
        // Must terminate without StackOverflowError and preserve safe declarative progress skin.
        assertTrue(result.hasValidSkins)
    }

    @Test
    fun `sanitizes IDs, BiDi control characters, Unicode line separators, and hex accent colors`() {
        assertEquals("my-skin_01", MochyPlayerSkinParser.sanitizeId("  ../My Skin_01!@#  "))
        assertEquals("Clean Name", MochyPlayerSkinParser.sanitizeText("Clean\u202E\u2028\u2029\u0007   Name\n", 40))
        assertNull(MochyPlayerSkinParser.parseSanitizedAccentArgb("not-a-color"))
        assertNull(MochyPlayerSkinParser.parseSanitizedAccentArgb("#12345"))
        // Near-black hex is gently lifted so it stays visible on Noir surfaces.
        val lifted = MochyPlayerSkinParser.parseSanitizedAccentArgb("#050505")
        assertNotNull(lifted)
        val r = ((lifted!! shr 16) and 0xFF).toInt()
        assertTrue("Expected lifted red channel >= 72, got $r", r >= 72)
        // Transparent 8-digit hex hit targets (#00000000) are ignored as accent colors.
        assertNull(MochyPlayerSkinParser.parseSanitizedAccentArgb("#00000000"))
        assertNull(MochyPlayerSkinParser.parseSanitizedAccentArgb("#1AFFFFFF"))
        // Normal vivid hex preserves RGB verbatim with opaque alpha.
        assertEquals(0xFF1DB954L, MochyPlayerSkinParser.parseSanitizedAccentArgb("#1DB954"))
        assertEquals(0xFF1DB954L, MochyPlayerSkinParser.parseSanitizedAccentArgb("#801DB954"))
        assertEquals(PlayerStyleSpec.MOCHY_PREFIX, "mochy:")
    }

    @Test
    fun `parses real-world Mochy skin schema with shaders, scroll, transparent progress hit target, action playPause, and variants`() {
        val spacers = (1..600).joinToString(",") { """{"type":"space","height":4}""" }
        val raw =
            """
            {
              "id": "m0ch-y",
              "name": "m0ch-Y",
              "font": { "regular": "fonts/Regular.ttf" },
              "look": { "playerStyle": "MODULE" },
              "player": {
                "id": "m0ch-y-main",
                "name": "m0ch-Y",
                "lyricsPage": { "blocks": [ { "type": "lyrics" } ] },
                "queuePage": { "blocks": [ { "type": "queue" } ] },
                "blocks": [
                  {
                    "type": "stack",
                    "blocks": [
                      { "type": "shader", "shader": "shaders/dots-bg.agsl" },
                      $spacers,
                      { "type": "progress", "style": "thick", "color": "#00000000", "track": "#00000000" },
                      { "type": "progress", "style": "thick", "color": "#8D8D8D", "track": "#272727" },
                      { "type": "box", "fill": "#8D8D8D", "action": "playPause" },
                      { "type": "scroll", "blocks": [ { "type": "cover", "shape": "rounded" } ] }
                    ]
                  }
                ],
                "variants": [
                  {
                    "id": "m0ch-y-mochy",
                    "name": "Mochy",
                    "blocks": [
                      { "type": "progress", "style": "line", "color": "#E0E0E0" },
                      { "type": "box", "fill": "#FFFFFF", "action": "playPause" }
                    ]
                  }
                ]
              }
            }
            """.trimIndent()

        val result = MochyPlayerSkinParser.parse("m0ch-y", "m0ch-Y", "mxnulpz", obj(raw))
        assertTrue(result.hasValidSkins)
        assertEquals(2, result.skins.size)
        assertFalse("shader" in result.ignoredFeatures)
        assertFalse("font" in result.ignoredFeatures)
        assertFalse("lyricsPage" in result.ignoredFeatures)
        assertFalse("queuePage" in result.ignoredFeatures)
        assertTrue(result.skins.all { it.hasDslLayout })

        val main = result.skins[0]
        assertEquals("mochy:m0ch-y:m0ch-y-main", main.id)
        assertEquals("m0ch-Y", main.displayName)
        assertEquals(PlayerSeekBarStyle.APPLE_LINE, main.seekBarStyle)
        assertEquals(PlayerPlayButtonStyle.CIRCLE_ACCENT, main.playButtonStyle)
        assertEquals(0xFF8D8D8DL, main.fixedAccentColorArgb)

        val variant = result.skins[1]
        assertEquals("mochy:m0ch-y:m0ch-y-mochy", variant.id)
        assertEquals("Mochy", variant.displayName)
        assertEquals(PlayerSeekBarStyle.SLIM_LINE, variant.seekBarStyle)
        assertEquals(PlayerPlayButtonStyle.CIRCLE_CONTRAST, variant.playButtonStyle)
        assertEquals(0xFFE0E0E0L, variant.fixedAccentColorArgb)
    }

    @Test
    fun `rejects surface blocks fail-closed inside player header, lyricsPage, and queuePage`() {
        val headerObjSurface =
            """
            {
              "id": "hdr-obj",
              "player": {
                "header": { "type": "surface", "view": "gl" },
                "blocks": [ { "type": "progress", "style": "line" } ]
              }
            }
            """.trimIndent()
        val resHdrObj = MochyPlayerSkinParser.parse("hdr-obj", "Hdr Obj", null, obj(headerObjSurface))
        assertFalse(resHdrObj.hasValidSkins)
        assertEquals(1, resHdrObj.rejectedSurfaceCount)

        val headerArrSurface =
            """
            {
              "id": "hdr-arr",
              "player": {
                "header": [ { "type": "row", "blocks": [ { "type": "surface" } ] } ],
                "blocks": [ { "type": "progress", "style": "line" } ]
              }
            }
            """.trimIndent()
        val resHdrArr = MochyPlayerSkinParser.parse("hdr-arr", "Hdr Arr", null, obj(headerArrSurface))
        assertFalse(resHdrArr.hasValidSkins)
        assertEquals(1, resHdrArr.rejectedSurfaceCount)

        val lyricsPageSurface =
            """
            {
              "id": "lp-surf",
              "player": {
                "blocks": [ { "type": "progress", "style": "line" } ],
                "lyricsPage": {
                  "blocks": [
                    { "type": "box", "blocks": [ { "type": "surface" } ] }
                  ]
                }
              }
            }
            """.trimIndent()
        val resLp = MochyPlayerSkinParser.parse("lp-surf", "LP Surf", null, obj(lyricsPageSurface))
        assertFalse(resLp.hasValidSkins)
        assertEquals(1, resLp.rejectedSurfaceCount)

        val queuePageSurface =
            """
            {
              "id": "qp-surf",
              "player": {
                "blocks": [ { "type": "progress", "style": "line" } ],
                "queuePage": {
                  "blocks": [
                    { "type": "queue", "style": "mochy" },
                    { "type": "surface" }
                  ]
                }
              }
            }
            """.trimIndent()
        val resQp = MochyPlayerSkinParser.parse("qp-surf", "QP Surf", null, obj(queuePageSurface))
        assertFalse(resQp.hasValidSkins)
        assertEquals(1, resQp.rejectedSurfaceCount)
    }

    @Test
    fun `parses nested variants inside players array and rejects surface inside nested variant`() {
        val raw =
            """
            {
              "id": "miku-like",
              "name": "Miku Like",
              "players": [
                {
                  "id": "neon",
                  "name": "Neon Night",
                  "blocks": [ { "type": "progress", "style": "thick" } ],
                  "variants": [
                    { "id": "pink", "name": "Pink", "values": { "glow": "#FF5CA8" } },
                    { "id": "bad", "name": "Bad", "blocks": [ { "type": "surface" } ] }
                  ]
                }
              ]
            }
            """.trimIndent()
        val result = MochyPlayerSkinParser.parse("miku-like", "Miku Like", null, obj(raw))
        assertEquals(1, result.rejectedSurfaceCount)
        assertEquals(2, result.skins.size)
        assertEquals("mochy:miku-like:neon", result.skins[0].id)
        assertEquals("mochy:miku-like:pink", result.skins[1].id)
        assertTrue(result.skins.all { it.hasDslLayout })
    }

    @Test
    fun `scans root sheets fail-closed for surface blocks and skips variants of surface-rejected parents`() {
        val raw =
            """
            {
              "id": "sheet-sec",
              "name": "Sheet Sec",
              "look": { "accentColor": "#FF6B35" },
              "sheets": {
                "bad": { "blocks": [ { "type": "surface", "view": "gl" } ] }
              },
              "player": {
                "blocks": [ { "type": "surface", "view": "gl" } ],
                "variants": [
                  { "id": "child", "name": "Child Variant" }
                ]
              }
            }
            """.trimIndent()
        val result = MochyPlayerSkinParser.parse("sheet-sec", "Sheet Sec", null, obj(raw))
        assertFalse("Parent with surface must fail closed and never emit look-only child variants", result.hasValidSkins)
        assertEquals(2, result.rejectedSurfaceCount)
        assertTrue("surface" in result.ignoredFeatures)
        assertFalse("sheets must not be recorded as ignored", "sheets" in result.ignoredFeatures)
    }
}
