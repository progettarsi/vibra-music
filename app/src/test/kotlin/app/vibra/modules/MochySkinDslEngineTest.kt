/*
 * Vibra (2026) — JVM unit tests for the sandboxed Mochy player DSL engine, AGSL validator,
 * bundle store, settings store, condition evaluator, and real m0ch-Y_v1.1.zip schema.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.graphics.Color
import app.vibra.modules.http.HttpAddonManifest
import app.vibra.modules.mochy.MochyArchiveStream
import app.vibra.modules.mochy.MochyPlayerSkinParser
import app.vibra.modules.mochy.skin.MochyAgslValidator
import app.vibra.modules.mochy.skin.MochyAnimateSpec
import app.vibra.modules.mochy.skin.MochyBlock
import app.vibra.modules.mochy.skin.MochyBlockCommon
import app.vibra.modules.mochy.skin.MochyButtonKind
import app.vibra.modules.mochy.skin.MochyConditionContext
import app.vibra.modules.mochy.skin.MochyConditionEvaluator
import app.vibra.modules.mochy.skin.MochyKeyframeSpec
import app.vibra.modules.mochy.skin.MochyKeyframeStop
import app.vibra.modules.mochy.skin.MochyOnTriggerSpec
import app.vibra.modules.mochy.skin.MochyPoseProp
import app.vibra.modules.mochy.skin.MochySheetKind
import app.vibra.modules.mochy.skin.MochySkinBundleStore
import app.vibra.modules.mochy.skin.MochySkinDslParser
import app.vibra.modules.mochy.skin.MochySkinLimits
import app.vibra.modules.mochy.skin.MochySkinSetting
import app.vibra.modules.mochy.skin.MochySkinSettingKind
import app.vibra.modules.mochy.skin.MochySkinSettingsStore
import app.vibra.modules.mochy.skin.MochyTokenTrack
import app.vibra.modules.mochy.skin.MochyTokenValues
import app.vibra.ui.haptics.VibraHaptics
import app.vibra.ui.player.mochy.MochyKeyframeSampler
import app.vibra.ui.player.mochy.MochyLyricClock
import app.vibra.ui.player.mochy.MochyPoseSum
import app.vibra.ui.player.mochy.MochyRuntimeSnapshot
import app.vibra.ui.player.mochy.MochyScrubState
import app.vibra.ui.player.mochy.MochySkinActions
import app.vibra.ui.player.mochy.MochySkinClock
import app.vibra.ui.player.mochy.MochyTimedLyric
import app.vibra.ui.player.mochy.computeMochyStyleTones
import app.vibra.ui.player.mochy.dispatchMochyInteraction
import app.vibra.ui.player.mochy.doesVisibleTreeNeedLiveClock
import app.vibra.ui.player.mochy.fillsColumn
import app.vibra.ui.player.mochy.formatSliderSettingValue
import app.vibra.ui.player.mochy.isMochyTargetActive
import app.vibra.ui.player.mochy.normalizeMochyCodec
import app.vibra.ui.player.mochy.resolveDynamicImageToken
import app.vibra.ui.player.mochy.resolveEffectiveUserScale
import app.vibra.ui.player.mochy.snapSliderSettingValue
import app.vibra.ui.player.mochy.resolveScaleFactor
import app.vibra.ui.player.mochy.shouldExecuteMochyAction
import app.vibra.ui.player.mochy.shouldUseDslFlyingCover
import app.vibra.ui.player.mochy.solarIconForButton
import app.vibra.ui.player.mochy.solarIconForSheet
import app.vibra.ui.player.mochy.stretchesInRow
import app.vibra.ui.theme.VibraIcons
import org.junit.Assume.assumeTrue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MochySkinDslEngineTest {
    @Test
    fun `condition evaluator supports flags negations settings and boolean precedence`() {
        val ctx =
            MochyConditionContext(
                isPlaying = true,
                isLiked = false,
                hasNext = true,
                isLandscape = false,
                isLossless = true,
                settings =
                    mapOf(
                        "bottomSlot" to "dots",
                        "progressStyle" to "metal",
                        "lyricsBold" to "true",
                        "tabText" to "false",
                    ),
            )

        assertTrue(MochyConditionEvaluator.evaluate(null, ctx))
        assertTrue(MochyConditionEvaluator.evaluate("", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("@playing", ctx))
        assertFalse(MochyConditionEvaluator.evaluate("!@playing", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("!@landscape && @lossless", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("bottomSlot=dots && progressStyle!=solid", ctx))
        assertFalse(MochyConditionEvaluator.evaluate("bottomSlot=scope && progressStyle!=solid", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("bottomSlot=scope || progressStyle=metal", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("lyricsBold", ctx))
        assertFalse(MochyConditionEvaluator.evaluate("tabText", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("!tabText", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("@playing && !@liked && @hasNext", ctx))
    }

    @Test
    fun `token interpolation resolves playback lyrics and stream info tokens cleanly`() {
        val tokens =
            MochyTokenValues(
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up",
                elapsed = "1:24",
                remaining = "-2:39",
                length = "4:03",
                codec = "FLAC",
                kbps = "945",
                line = "Waiting in a car",
                nextLine = "Waiting for a ride in the dark",
            )

        assertEquals(
            "Lossless / 945kbps",
            MochyConditionEvaluator.interpolate("Lossless / {kbps}kbps", tokens),
        )
        assertEquals(
            "FLAC / 945kbps — Midnight City",
            MochyConditionEvaluator.interpolate("{codec} / {kbps}kbps — {title}", tokens),
        )
        assertEquals(
            "1:24 / -2:39",
            MochyConditionEvaluator.interpolate("{elapsed} / {remaining}", tokens),
        )
        assertTrue(MochyConditionEvaluator.containsTimeToken("pos {elapsed}"))
        assertFalse(MochyConditionEvaluator.containsTimeToken("{title} - {artist}"))
        assertTrue(MochyConditionEvaluator.containsLyricsToken("{line}"))
    }

    @Test
    fun `AGSL validator accepts safe shaders with bounded loops and vec uniforms`() {
        val safeShader =
            """
            // Safe bounded shader
            uniform float2 size;
            uniform float time;
            uniform float playing;
            uniform vec3 accent;
            uniform float dotsMode;

            half4 main(float2 p) {
                float acc = 0.0;
                for (int i = 0; i < 8; i++) {
                    acc += sin(time + float(i)) * playing;
                }
                return half4(half3(accent) * half(0.5 + acc * 0.01), 1.0);
            }
            """.trimIndent()

        val result = MochyAgslValidator.validate(safeShader)
        assertTrue("Expected Valid result, got $result", result is MochyAgslValidator.ValidationResult.Valid)
        val valid = result as MochyAgslValidator.ValidationResult.Valid
        assertTrue(valid.usesTime)
        assertFalse(valid.usesAudio)
        assertFalse(valid.usesProgress)
        assertEquals(2, valid.uniforms["size"]?.arity)
        assertEquals(3, valid.uniforms["accent"]?.arity)
        assertEquals(1, valid.uniforms["dotsMode"]?.arity)
    }

    @Test
    fun `AGSL validator blocks forbidden uniforms comment bypasses while loops and unbounded for loops`() {
        val commentBypassUniform =
            """
            uniform /* trick */ shader inputTex;
            half4 main(float2 p) { return inputTex.eval(p); }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(commentBypassUniform) is MochyAgslValidator.ValidationResult.Rejected)

        val whileLoop =
            """
            uniform float2 size;
            half4 main(float2 p) {
                int i = 0;
                while /* sneaky */ (i < 10) { i++; }
                return half4(1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(whileLoop) is MochyAgslValidator.ValidationResult.Rejected)

        val tooManyIterations =
            """
            uniform float2 size;
            half4 main(float2 p) {
                float s = 0.0;
                for (int i = 0; i < 120; i++) { s += 0.01; }
                return half4(s, s, s, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(tooManyIterations) is MochyAgslValidator.ValidationResult.Rejected)

        val nestedProductOverflow =
            """
            uniform float2 size;
            half4 main(float2 p) {
                float s = 0.0;
                for (int i = 0; i < 20; i++) {
                    for (int j = 0; j < 20; j++) {
                        s += 0.001;
                    }
                }
                return half4(s, s, s, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(nestedProductOverflow) is MochyAgslValidator.ValidationResult.Rejected)

        val dynamicBound =
            """
            uniform float n;
            half4 main(float2 p) {
                float s = 0.0;
                for (int i = 0; i < n; i++) { s += 0.1; }
                return half4(s, s, s, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(dynamicBound) is MochyAgslValidator.ValidationResult.Rejected)
    }

    @Test
    fun `bundle store extracts safe assets blocks traversal skips executables and cleans up`() {
        val tempRoot = Files.createTempDirectory("vibra_mochy_bundle_test").toFile()
        try {
            val zipBytes =
                buildZip(
                    "manifest.json" to """{"id":"demo","name":"Demo","player":{"blocks":[]}}""".toByteArray(),
                    "fonts/Regular.ttf" to ByteArray(64) { 1 },
                    "shaders/bg.agsl" to "half4 main(float2 p){return half4(0.0,0.0,0.0,1.0);}".toByteArray(),
                    "images/logo.png" to ByteArray(32) { 2 },
                    "evil.apk" to ByteArray(32) { 3 },
                    "classes.dex" to ByteArray(32) { 4 },
                    "update_manifest.py" to "print('hi')".toByteArray(),
                    "__MACOSX/._manifest.json" to ByteArray(16),
                    "../escape.ttf" to ByteArray(16),
                )

            val extracted =
                MochySkinBundleStore.installFromZipStream(
                    skinsRootDir = tempRoot,
                    moduleId = "demo",
                    zipStream = ByteArrayInputStream(zipBytes),
                )
            assertNotNull("Expected safe bundle extraction to succeed", extracted)
            assertTrue("manifest.json" in extracted!!.extractedRelativePaths)
            assertTrue("fonts/Regular.ttf" in extracted.extractedRelativePaths)
            assertTrue("shaders/bg.agsl" in extracted.extractedRelativePaths)
            assertTrue("images/logo.png" in extracted.extractedRelativePaths)
            assertFalse("evil.apk" in extracted.extractedRelativePaths)
            assertFalse("classes.dex" in extracted.extractedRelativePaths)
            assertFalse("update_manifest.py" in extracted.extractedRelativePaths)
            assertFalse(File(tempRoot, "escape.ttf").exists())
            assertNull(MochySkinBundleStore.resolveAssetFile(extracted.bundleDir, "../escape.ttf"))
            assertNotNull(MochySkinBundleStore.resolveAssetFile(extracted.bundleDir, "shaders/bg.agsl"))
            assertNotNull(MochySkinBundleStore.loadManifestJson(tempRoot, "demo"))

            // Atomic overwrite with new version preserves integrity.
            val updatedZip =
                buildZip(
                    "manifest.json" to """{"id":"demo","name":"Demo v2","player":{"blocks":[]}}""".toByteArray(),
                )
            val updated =
                MochySkinBundleStore.installFromZipStream(
                    skinsRootDir = tempRoot,
                    moduleId = "demo",
                    zipStream = ByteArrayInputStream(updatedZip),
                )
            assertNotNull(updated)
            assertTrue(MochySkinBundleStore.loadManifestJson(tempRoot, "demo")!!.contains("Demo v2"))
            assertNull(MochySkinBundleStore.resolveAssetFile(updated!!.bundleDir, "shaders/bg.agsl"))

            // Oversized manifest triggers byte cap rejection.
            val hugeManifest = ByteArray(MochySkinLimits.MAX_MANIFEST_BYTES + 128) { 'a'.code.toByte() }
            val rejected =
                MochySkinBundleStore.installFromZipStream(
                    skinsRootDir = tempRoot,
                    moduleId = "huge",
                    zipStream = ByteArrayInputStream(buildZip("manifest.json" to hugeManifest)),
                )
            assertNull(rejected)

            // tidyBundles removes unkept directories and deleteBundle cleans up.
            MochySkinBundleStore.tidyBundles(tempRoot, keepModuleIds = emptySet())
            assertNull(MochySkinBundleStore.loadManifestJson(tempRoot, "demo"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `skin settings store merges defaults toggles values and round-trips JSON`() {
        val store = MochySkinSettingsStore.inMemoryForTest()
        val defaults =
            listOf(
                MochySkinSetting(
                    key = "bottomSlot",
                    label = "Bottom slot",
                    description = "",
                    kind = MochySkinSettingKind.SELECT,
                    defaultValue = "dots",
                ),
                MochySkinSetting(
                    key = "lyricsBold",
                    label = "Bold lyrics",
                    description = "",
                    kind = MochySkinSettingKind.TOGGLE,
                    defaultValue = "false",
                ),
            )

        assertEquals("dots", store.settingsFor("m0ch-y", defaults)["bottomSlot"])
        assertEquals("false", store.settingsFor("m0ch-y", defaults)["lyricsBold"])

        store.setSetting("m0ch-y", "bottomSlot", "scope")
        assertTrue(store.toggleSetting("m0ch-y", "lyricsBold", defaultValue = false))
        assertEquals("scope", store.settingsFor("m0ch-y", defaults)["bottomSlot"])
        assertEquals("true", store.settingsFor("m0ch-y", defaults)["lyricsBold"])

        val encoded = store.encodeForTest()
        val restored = MochySkinSettingsStore.inMemoryForTest()
        restored.hydrateFromJsonForTest(encoded)
        assertEquals("scope", restored.settingsFor("m0ch-y", defaults)["bottomSlot"])
        assertEquals("true", restored.settingsFor("m0ch-y", defaults)["lyricsBold"])

        restored.resetModule("m0ch-y")
        assertEquals("dots", restored.settingsFor("m0ch-y", defaults)["bottomSlot"])
    }

    @Test
    fun `DSL parser enforces fail-closed surface rejection and sanitizes SVG paths`() {
        val manifestWithSurface =
            """
            {
              "id": "bad-surface",
              "name": "Bad Surface",
              "player": {
                "blocks": [
                  { "type": "surface", "id": "gl-canvas" },
                  { "type": "text", "text": "{title}" }
                ]
              }
            }
            """.trimIndent()
        val parsed = MochySkinDslParser.parseJson("bad-surface", manifestWithSurface)
        assertNotNull(parsed)
        assertEquals(0, parsed!!.players.size)
        assertEquals(1, parsed.rejectedSurfaceCount)

        val badPathManifest =
            """
            {
              "id": "svg-test",
              "name": "SVG Test",
              "player": {
                "blocks": [
                  { "type": "path", "d": "M 0 0 L 24 24", "size": 20 },
                  { "type": "path", "d": "javascript:alert(1)", "size": 20 }
                ]
              }
            }
            """.trimIndent()
        val svgDoc = MochySkinDslParser.parseJson("svg-test", badPathManifest)
        assertNotNull(svgDoc)
        assertEquals(1, svgDoc!!.players.size)
        assertEquals(1, svgDoc.players[0].blocks.size)
        assertTrue(svgDoc.players[0].blocks[0] is MochyBlock.PathBlock)
    }

    @Test
    fun `live clock predicate stays false when paused or static dotsMode is active`() {
        val staticDotsBlock =
            MochyBlock.ShaderBlock(
                common = MochyBlockCommon(whenExpr = "dotsMode=static"),
                shaderPath = "shaders/dots-bg.agsl",
                uniforms = mapOf("dotsMode" to 1f),
            )
        val liveDotsBlock =
            MochyBlock.ShaderBlock(
                common = MochyBlockCommon(whenExpr = "dotsMode=live"),
                shaderPath = "shaders/dots-bg.agsl",
                uniforms = mapOf("dotsMode" to 0f),
            )
        val blocks = listOf(staticDotsBlock, liveDotsBlock)

        val staticCtx = MochyConditionContext(isPlaying = true, settings = mapOf("dotsMode" to "static"))
        assertFalse(doesVisibleTreeNeedLiveClock(blocks, staticCtx, isPlaying = true, isScrubbing = false))

        val liveCtx = MochyConditionContext(isPlaying = true, settings = mapOf("dotsMode" to "live"))
        assertTrue(doesVisibleTreeNeedLiveClock(blocks, liveCtx, isPlaying = true, isScrubbing = false))
        assertFalse(doesVisibleTreeNeedLiveClock(blocks, liveCtx, isPlaying = false, isScrubbing = false))
    }

    @Test
    fun `keyframe sampler interpolates stops accurately`() {
        val spec =
            MochyKeyframeSpec(
                name = "tapPop",
                stops =
                    listOf(
                        MochyKeyframeStop(fraction = 0f, scale = 1f, x = 0f),
                        MochyKeyframeStop(fraction = 0.5f, scale = 0.9f, x = 10f),
                        MochyKeyframeStop(fraction = 1f, scale = 1f, x = 20f),
                    ),
            )
        val mid = MochyKeyframeSampler.sample(spec, 0.5f)
        assertEquals(0.9f, mid.scale, 0.001f)
        assertEquals(10f, mid.x, 0.001f)

        val quarter = MochyKeyframeSampler.sample(spec, 0.25f)
        assertEquals(0.95f, quarter.scale, 0.001f)
        assertEquals(5f, quarter.x, 0.001f)
    }

    @Test
    fun `agsl validator blocks unbraced nested loops, induction mutation, helper loop chains, and non-finite bounds`() {
        val unbracedNested =
            """
            half4 main(float2 coord) {
                float s = 0.0;
                for (int i = 0; i < 64; i++)
                    for (int j = 0; j < 64; j++) {
                        s += 0.001;
                    }
                return half4(s, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(unbracedNested) is MochyAgslValidator.ValidationResult.Rejected)

        val mutatedInduction =
            """
            half4 main(float2 coord) {
                float s = 0.0;
                for (int i = 0; i < 8; i++) {
                    i--;
                    s += 0.1;
                }
                return half4(s, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(mutatedInduction) is MochyAgslValidator.ValidationResult.Rejected)

        val helperChain =
            """
            float helper() {
                float acc = 0.0;
                for (int j = 0; j < 32; j++) {
                    acc += 0.01;
                }
                return acc;
            }
            half4 main(float2 coord) {
                float s = 0.0;
                for (int i = 0; i < 32; i++) {
                    s += helper();
                }
                return half4(s, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(helperChain) is MochyAgslValidator.ValidationResult.Rejected)

        val infiniteBound =
            """
            half4 main(float2 coord) {
                float s = 0.0;
                for (float i = 0.0; i < 1e400; i += 1.0) {
                    s += 0.1;
                }
                return half4(s, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(infiniteBound) is MochyAgslValidator.ValidationResult.Rejected)

        val inoutBypass =
            """
            void resetIdx(inout int idx) {
                idx = 0;
            }
            half4 main(float2 coord) {
                float s = 0.0;
                for (int i = 0; i < 8; i++) {
                    resetIdx(i);
                    s += 0.01;
                }
                return half4(s, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(inoutBypass) is MochyAgslValidator.ValidationResult.Rejected)

        val matrixHelperChain =
            """
            float2x2 spinMat() {
                float acc = 0.0;
                for (int j = 0; j < 32; j++) {
                    acc += 0.01;
                }
                return float2x2(acc, 0.0, 0.0, acc);
            }
            half4 main(float2 coord) {
                float2 v = float2(1.0, 0.0);
                for (int i = 0; i < 32; i++) {
                    v = spinMat() * v;
                }
                return half4(v.x, v.y, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(matrixHelperChain) is MochyAgslValidator.ValidationResult.Rejected)

        val intVecHelperChain =
            """
            int2 countVec() {
                int acc = 0;
                for (int j = 0; j < 32; j++) {
                    acc += 1;
                }
                return int2(acc, acc);
            }
            half4 main(float2 coord) {
                int2 v = int2(0, 0);
                for (int i = 0; i < 32; i++) {
                    v += countVec();
                }
                return half4(float(v.x) * 0.001, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(intVecHelperChain) is MochyAgslValidator.ValidationResult.Rejected)
    }

    @Test
    fun `bundle store rejects duplicate manifest entries and cleans up staging directories on failure`() {
        val tempRoot = Files.createTempDirectory("vibra_dup_manifest_test").toFile()
        try {
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"id":"dup","name":"Safe"}""".toByteArray())
                zos.closeEntry()
                // Leading slash bypasses ZipOutputStream's duplicate check but normalizes to "manifest.json".
                zos.putNextEntry(ZipEntry("/manifest.json"))
                zos.write("""{"id":"dup","name":"Evil"}""".toByteArray())
                zos.closeEntry()
            }
            val result =
                MochySkinBundleStore.installFromZipStream(
                    skinsRootDir = tempRoot,
                    moduleId = "dup",
                    zipStream = ByteArrayInputStream(baos.toByteArray()),
                )
            assertNull("Duplicate manifest.json archive must be rejected", result)
            val leftover = tempRoot.listFiles()?.map { it.name }.orEmpty()
            assertTrue("No staging_* directories may leak after failed extraction: $leftover", leftover.none { it.startsWith("staging_") })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `optional external mochy archive fixture parses cleanly when provided via system property`() {
        val propPath = System.getProperty("vibra.test.mochyZip")?.takeIf { it.isNotBlank() } ?: return
        val zipFile = File(propPath)
        if (!zipFile.isFile) return

        val tempRoot = Files.createTempDirectory("vibra_real_mochy_test").toFile()
        try {
            val extracted =
                zipFile.inputStream().use { input ->
                    MochySkinBundleStore.installFromZipStream(
                        skinsRootDir = tempRoot,
                        moduleId = "m0ch-y",
                        zipStream = input,
                    )
                }
            assertNotNull("External archive must extract cleanly", extracted)
            assertFalse("Python scripts must never be extracted", "update_manifest.py" in extracted!!.extractedRelativePaths)

            val manifestJson = MochySkinBundleStore.loadManifestJson(tempRoot, "m0ch-y")
            assertNotNull(manifestJson)

            val doc = MochySkinDslParser.parseJson("m0ch-y", manifestJson!!, extracted.bundleDir.path)
            assertNotNull("Manifest must parse into MochySkinDocument", doc)
            assertEquals(0, doc!!.rejectedSurfaceCount)
            assertTrue(doc.players.isNotEmpty())
            assertTrue(doc.players[0].blocks.isNotEmpty())
            // Verify menuStyle & menu parsed on primary player and inherited by variants.
            val primary = doc.players[0]
            assertNotNull("m0ch-Y must parse menuStyle", primary.menuStyle)
            assertEquals("pill", primary.menuStyle!!.layout)
            assertTrue("m0ch-Y must parse custom menu items", primary.menu.any { it.action == "customise" })
            for (variant in doc.players.drop(1)) {
                assertEquals("Variant ${variant.id} must inherit menuStyle", primary.menuStyle, variant.menuStyle)
            }

            ZipFile(zipFile).use { zf ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (!e.isDirectory && e.name.endsWith(".agsl")) {
                        val src = zf.getInputStream(e).bufferedReader().use { it.readText() }
                        val res = MochyAgslValidator.validate(src)
                        assertTrue("Shader ${e.name} failed validation: $res", res is MochyAgslValidator.ValidationResult.Valid)
                    }
                }
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `CSS styles cascade merges type and classes safely while stripping type and blocks`() {
        val manifest =
            """
            {
              "id": "cascade-test",
              "name": "Cascade Test",
              "player": {
                "menuStyle": { "layout": "pill", "fill": "#1C1C1C", "dim": 0.72, "showDefaults": true },
                "menu": [
                  { "title": "Skin Settings", "action": "customise", "when": "@playing", "icon": "images/gear.png" },
                  { "title": "Bad Icon", "action": "queue", "icon": "../escape.png" }
                ],
                "styles": {
                  "box": { "corner": 12, "type": "surface", "blocks": [{"type": "surface"}] },
                  ".btn": { "fill": "#112233", "stroke": 1, "strokeColor": "#445566" },
                  ".accent": { "fill": "#AABBCC" }
                },
                "blocks": [
                  { "type": "box", "class": "btn accent", "origin": "top left", "blocks": [] }
                ],
                "variants": [
                  { "id": "alt", "name": "Alt", "blocks": [{ "type": "text", "text": "{title}" }] }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("cascade-test", manifest)
        assertNotNull(doc)
        assertEquals(0, doc!!.rejectedSurfaceCount)
        assertEquals(2, doc.players.size)

        val primary = doc.players[0]
        assertEquals("pill", primary.menuStyle?.layout)
        assertEquals(2, primary.menu.size)
        assertEquals("images/gear.png", primary.menu[0].iconPath)
        assertEquals("@playing", primary.menu[0].whenExpr)
        assertNull("Traversal icon path must be stripped", primary.menu[1].iconPath)

        // Variant must inherit parent's menuStyle.
        assertEquals(primary.menuStyle, doc.players[1].menuStyle)

        val box = primary.blocks[0] as MochyBlock.BoxBlock
        assertEquals(12f, box.corner, 0.001f)
        assertEquals(0xFFAABBCCL, box.fillArgb)
        assertEquals(1f, box.stroke, 0.001f)
        assertEquals(0xFF445566L, box.strokeColorArgb)
        assertEquals(0f, box.common.originX, 0.001f)
        assertEquals(0f, box.common.originY, 0.001f)
    }

    @Test
    fun `AGSL validator detects position and lyrics uniforms cleanly`() {
        val shader =
            """
            uniform float2 size;
            uniform float position;
            uniform float lineProgress;
            uniform float singing;
            half4 main(float2 p) {
                return half4(half(lineProgress), half(singing), half(fract(position)), 1.0);
            }
            """.trimIndent()
        val res = MochyAgslValidator.validate(shader)
        assertTrue(res is MochyAgslValidator.ValidationResult.Valid)
        val valid = res as MochyAgslValidator.ValidationResult.Valid
        assertTrue(valid.usesPosition)
        assertTrue(valid.usesLyrics)
        assertFalse(valid.usesTime)
    }

    @Test
    fun `MochyScrubState interpolates smoothly with speed cap and holds post-seek grace without snap-back`() {
        var nowMs = 1_000L
        val scrub = MochyScrubState(nowUptimeMs = { nowMs })
        val clock = MochySkinClock()

        scrub.updatePlayback(positionMs = 10_000L, durationMs = 100_000L, speed = 1.5f)
        nowMs = 1_200L
        // +200 ms * 1.5x = +300 ms -> 10_300 ms
        assertEquals(10_300L, scrub.displayPositionMsSmooth(clock, isPlaying = true))
        // Paused does not extrapolate.
        assertEquals(10_000L, scrub.displayPositionMsSmooth(clock, isPlaying = false))

        // Clamp extrapolation at 450 ms during buffering stall.
        nowMs = 3_000L
        assertEquals(10_000L + (450L * 1.5f).toLong(), scrub.displayPositionMsSmooth(clock, isPlaying = true))

        // Scrub to 50% and release -> 50_000 ms, stale ExoPlayer tick during 500 ms grace is ignored.
        scrub.startScrub(0.5f)
        assertEquals(50_000L, scrub.displayPositionMs())
        val target = scrub.finishScrub()
        assertEquals(50_000L, target)
        nowMs += 100L
        scrub.updatePlayback(positionMs = 10_500L, durationMs = 100_000L) // stale ExoPlayer tick
        assertEquals(50_000L, scrub.displayPositionMs())
        assertEquals(0.5f, scrub.displayFractionSmooth(clock, isPlaying = false), 0.001f)

        // Once ExoPlayer aligns near target, updates resume normally.
        nowMs += 100L
        scrub.updatePlayback(positionMs = 50_200L, durationMs = 100_000L)
        assertEquals(50_200L, scrub.displayPositionMs())

        // Regression (Double-Check P1 #1): two consecutive paused taps within the 500 ms grace
        // window keep Compose snapshot subscriptions active for playbackPositionMsState & playbackFractionState.
        scrub.startScrub(0.25f)
        assertEquals(25_000L, scrub.finishScrub())
        val observedReads = mutableSetOf<Any>()
        androidx.compose.runtime.snapshots.Snapshot.observe(readObserver = { observedReads += it }) {
            assertEquals(25_000L, scrub.displayPositionMs())
            assertEquals(25_000L, scrub.displayPositionMsSmooth(clock, isPlaying = false))
            assertEquals(0.25f, scrub.displayFraction(), 0.001f)
        }
        assertTrue(
            "displayPositionMs/Smooth must keep reading playbackPositionMsState during grace",
            observedReads.contains(scrub.playbackPositionMsState),
        )
        assertTrue(
            "displayFraction must keep reading playbackFractionState during grace",
            observedReads.contains(scrub.playbackFractionState),
        )
        nowMs += 50L
        scrub.startScrub(0.75f)
        assertEquals(75_000L, scrub.finishScrub())
        assertEquals(75_000L, scrub.displayPositionMs())
        assertEquals(0.75f, scrub.displayFraction(), 0.001f)

        // Regression (Double-Check P2 #4): seeking when durationMs == 0 does not freeze visual fraction.
        val unknownDurScrub = MochyScrubState(nowUptimeMs = { nowMs })
        unknownDurScrub.startScrub(0.60f)
        assertEquals(0L, unknownDurScrub.finishScrub())
        assertEquals(0f, unknownDurScrub.displayFraction(), 0.001f)
        assertEquals(0f, unknownDurScrub.displayFractionSmooth(clock, isPlaying = false), 0.001f)
    }

    @Test
    fun `MochyLyricClock computes continuous lineProgress and live clock predicate tracks line animations`() {
        val lyricClock =
            MochyLyricClock(
                listOf(
                    MochyTimedLyric(startMs = 1_000L, endMs = 5_000L, text = "First line"),
                    MochyTimedLyric(startMs = 5_000L, endMs = 10_000L, text = "Second line"),
                ),
            )
        assertEquals(-1, lyricClock.lineIndex(500L))
        assertEquals(0, lyricClock.lineIndex(1_000L))
        assertEquals(0.5f, lyricClock.lineProgress(3_000L), 0.001f)
        assertTrue(lyricClock.isSinging(3_000L))
        assertEquals(1, lyricClock.lineIndex(7_500L))
        assertEquals(0.5f, lyricClock.lineProgress(7_500L), 0.001f)

        val lineAnimBlock =
            MochyBlock.TextBlock(
                common =
                    MochyBlockCommon(
                        animate = MochyAnimateSpec(keyframesName = "lyricHold", clock = "line", durationMs = 1_000),
                    ),
                text = "{line}",
            )
        val withLyrics = MochyConditionContext(isPlaying = true, hasLyrics = true)
        val noLyrics = MochyConditionContext(isPlaying = true, hasLyrics = false)
        assertTrue(doesVisibleTreeNeedLiveClock(listOf(lineAnimBlock), withLyrics, isPlaying = true, isScrubbing = false))
        assertFalse(doesVisibleTreeNeedLiveClock(listOf(lineAnimBlock), withLyrics, isPlaying = false, isScrubbing = false))
        assertFalse(doesVisibleTreeNeedLiveClock(listOf(lineAnimBlock), noLyrics, isPlaying = true, isScrubbing = false))
    }

    @Test
    fun `stretchesInRow respects explicit width and Next action never silently swallows taps`() {
        assertTrue(stretchesInRow(MochyBlock.ProgressBlock(common = MochyBlockCommon())))
        assertTrue(stretchesInRow(MochyBlock.VolumeBlock(common = MochyBlockCommon())))
        assertFalse(stretchesInRow(MochyBlock.ProgressBlock(common = MochyBlockCommon(width = 200f))))
        assertFalse(stretchesInRow(MochyBlock.BoxBlock(common = MochyBlockCommon(width = 80f), blocks = emptyList())))
        assertTrue(stretchesInRow(MochyBlock.TextBlock(common = MochyBlockCommon(), text = "Hi", wrap = false)))
        assertFalse(stretchesInRow(MochyBlock.TextBlock(common = MochyBlockCommon(), text = "Hi", wrap = true)))

        assertTrue(shouldExecuteMochyAction("next", hasNext = false))
        assertTrue(shouldExecuteMochyAction("skipNext", hasNext = false))
        assertTrue(shouldExecuteMochyAction("next", hasNext = true))
        assertTrue(shouldExecuteMochyAction("previous", hasNext = false))
        assertTrue(shouldExecuteMochyAction("playPause", hasNext = false))
    }

    @Test
    fun `MochyArchiveStream transparently unwraps MPCK binary container and passes standard ZIP`() {
        val innerZip = buildZip("manifest.json" to """{"packId":"smooth.lyrics","name":"Smooth Lyrics"}""".toByteArray())

        // Standard ZIP passes through untouched.
        java.util.zip.ZipInputStream(MochyArchiveStream.unwrap(ByteArrayInputStream(innerZip))).use { zis ->
            val entry = zis.nextEntry
            assertNotNull(entry)
            assertEquals("manifest.json", entry!!.name)
        }

        // MPCK binary container: 80-byte header with metaLen at offset 12 + metaLen dummy bytes + ZIP.
        val metaLen = 32
        val header = ByteArray(80)
        header[0] = 'M'.code.toByte()
        header[1] = 'P'.code.toByte()
        header[2] = 'C'.code.toByte()
        header[3] = 'K'.code.toByte()
        header[12] = ((metaLen ushr 24) and 0xFF).toByte()
        header[13] = ((metaLen ushr 16) and 0xFF).toByte()
        header[14] = ((metaLen ushr 8) and 0xFF).toByte()
        header[15] = (metaLen and 0xFF).toByte()
        val mpckBytes = header + ByteArray(metaLen) { 0x78 } + innerZip

        java.util.zip.ZipInputStream(MochyArchiveStream.unwrap(ByteArrayInputStream(mpckBytes))).use { zis ->
            val entry = zis.nextEntry
            assertNotNull("MPCK container must unwrap cleanly to inner ZIP", entry)
            assertEquals("manifest.json", entry!!.name)
            val text = zis.bufferedReader().readText()
            assertTrue(text.contains("smooth.lyrics"))
        }
    }

    @Test
    fun `HttpAddonManifest resolves Mochy Pack v2 packId, codePath, capabilities bitmask, and entryClass`() {
        val raw =
            """
            {
              "packId": "com.example.smoothlyrics",
              "name": "Smooth Lyrics",
              "version": "3.5.6",
              "codePath": "code/providers.apk",
              "capabilities": 512,
              "providers": [
                { "type": "lyrics", "entryClass": "com.example.SmoothLyricsEntry" }
              ]
            }
            """.trimIndent()
        val parsed = HttpAddonManifest.parse(raw)
        assertNotNull(parsed)
        val manifest = parsed!!.first
        assertEquals("com.example.smoothlyrics", manifest.resolvedId)
        assertEquals("code/providers.apk", manifest.resolvedCode)
        assertEquals("com.example.SmoothLyricsEntry", manifest.primaryEntryClass)
        assertTrue(app.vibra.modules.core.ModuleCapability.LYRICS in manifest.declaredCapabilities)
    }

    @Test
    fun `DSL parser supports button, lyrics, visualizer, bottomBar, header, multi-layer bg, and variant block inheritance`() {
        val manifest =
            """
            {
              "id": "universal-pack",
              "name": "Universal Pack",
              "player": {
                "background": [
                  { "type": "image", "image": "bg.webp", "opacity": 0.9 },
                  { "type": "image", "image": "stars.png", "opacity": 0.5, "animate": { "type": "drift", "speed": 1.5 } },
                  { "type": "shader", "shader": "aurora.agsl", "uniforms": { "glow": "${'$'}glow|#39C5BB", "speed": 1.2 } }
                ],
                "header": [
                  { "type": "button", "action": "close", "size": 36, "color": "ink" }
                ],
                "blocks": [
                  { "type": "lyrics", "size": 20, "color": "inkSoft", "sungColor": "${'$'}accentColor|#FFFFFFFF", "lines": 2 },
                  { "type": "visualizer", "style": "ring", "count": 24, "color": "#39C5BB" },
                  { "type": "button", "action": "rewind", "size": 40, "label": "-10s" },
                  { "type": "bottomBar", "style": "cards", "fill": "#22FFFFFF", "color": "#FFFFFFFF" }
                ],
                "variants": [
                  { "id": "soft", "name": "Soft Focus", "background": { "type": "ambient", "blur": 80, "dim": 0.25 } }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("universal-pack", manifest)
        assertNotNull(doc)
        assertEquals(2, doc!!.players.size)

        val primary = doc.players[0]
        assertEquals(3, primary.background.layers.size)
        assertEquals("image", primary.background.layers[0].type)
        assertEquals(1.5f, primary.background.layers[1].driftSpeed, 0.001f)
        assertEquals(0xFF39C5BBL, primary.background.layers[2].colorUniforms["glow"])
        assertEquals(1.2f, primary.background.layers[2].uniforms["speed"] ?: 0f, 0.001f)

        assertEquals(1, primary.headerBlocks.size)
        assertTrue(primary.headerBlocks[0] is MochyBlock.ButtonBlock)
        assertEquals(4, primary.blocks.size)
        assertTrue(primary.blocks[0] is MochyBlock.LyricsBlock)
        assertTrue(primary.usesLyricsTokens)
        assertTrue(primary.blocks[1] is MochyBlock.VisualizerBlock)
        assertTrue(primary.blocks[2] is MochyBlock.ButtonBlock)
        assertTrue(primary.blocks[3] is MochyBlock.BottomBarBlock)

        // Variant without explicit blocks inherits parent blocks & headerBlocks.
        val variant = doc.players[1]
        assertEquals("soft", variant.id)
        assertEquals("ambient", variant.background.type)
        assertEquals(primary.blocks.size, variant.blocks.size)
        assertEquals(primary.headerBlocks.size, variant.headerBlocks.size)
    }

    @Test
    fun `DSL parser supports lyricsPage, queuePage, QueueBlock, full-page LyricsBlock, and variant inheritance`() {
        val manifest =
            """
            {
              "id": "subpages-pack",
              "name": "Subpages Pack",
              "player": {
                "designWidth": 412,
                "background": { "type": "color", "color": "#141414" },
                "styles": {
                  ".qcard": { "corner": 16, "fill": "#22FFFFFF" }
                },
                "blocks": [
                  { "type": "title" }
                ],
                "lyricsPage": {
                  "padding": 20,
                  "align": "start",
                  "dim": 0.25,
                  "gap": 6,
                  "header": false,
                  "background": { "type": "ambient", "blur": 60, "dim": 0.15 },
                  "blocks": [
                    { "type": "lyrics", "style": "mochy", "header": false, "scale": 1.12, "grow": true, "sungColor": "#FF39C5BB" }
                  ]
                },
                "queuePage": {
                  "designWidth": 392,
                  "padding": 24,
                  "header": false,
                  "blocks": [
                    {
                      "type": "queue",
                      "class": "qcard",
                      "style": "mochy",
                      "limit": 25,
                      "scale": 1.08,
                      "color": "#FFEAEAEA",
                      "accent": "#FF39C5BB",
                      "header": true,
                      "grow": true
                    },
                    { "type": "volume" }
                  ]
                },
                "variants": [
                  {
                    "id": "inherited-variant",
                    "name": "Inherited Variant",
                    "blocks": [ { "type": "title" } ]
                  },
                  {
                    "id": "override-variant",
                    "name": "Override Variant",
                    "blocks": [ { "type": "title" } ],
                    "lyricsPage": {
                      "background": { "type": "blurredCover" },
                      "blocks": [ { "type": "lyrics", "style": "flow", "scale": 0.9 } ]
                    }
                  }
                ]
              }
            }
            """.trimIndent()

        val doc = MochySkinDslParser.parseJson("subpages-pack", manifest)
        assertNotNull(doc)
        assertEquals(0, doc!!.rejectedSurfaceCount)
        assertFalse("lyricsPage must not be ignored", "lyricsPage" in doc.ignoredFeatures)
        assertFalse("queuePage must not be ignored", "queuePage" in doc.ignoredFeatures)
        assertEquals(3, doc.players.size)

        val primary = doc.players[0]
        assertTrue("usesLyricsTokens must be true when lyricsPage is present", primary.usesLyricsTokens)
        assertTrue("usesVolumeOrDevice must propagate from queuePage", primary.usesVolumeOrDevice)

        val lp = primary.lyricsPage
        assertNotNull(lp)
        assertEquals(412f, lp!!.designWidth!!, 0.001f)
        assertEquals(20f, lp.padding, 0.001f)
        assertEquals("start", lp.align)
        assertEquals(0.25f, lp.dim, 0.001f)
        assertEquals(6f, lp.gap, 0.001f)
        assertFalse(lp.showHeader)
        assertEquals("ambient", lp.background.type)
        assertEquals(1, lp.blocks.size)
        val lyricsBlock = lp.blocks[0] as MochyBlock.LyricsBlock
        assertEquals("mochy", lyricsBlock.style)
        assertFalse(lyricsBlock.showHeader)
        assertEquals(1.12f, lyricsBlock.scale, 0.001f)
        assertEquals(1f, lyricsBlock.common.scale, 0.001f)
        assertTrue(lyricsBlock.common.grow)
        assertEquals(0xFF39C5BBL, lyricsBlock.sungColorArgb)

        val qp = primary.queuePage
        assertNotNull(qp)
        assertEquals(392f, qp!!.designWidth!!, 0.001f)
        assertEquals(24f, qp.padding, 0.001f)
        assertFalse(qp.showHeader)
        // Omitted background on queuePage inherits parent player background.
        assertEquals(primary.background, qp.background)
        assertEquals(2, qp.blocks.size)
        val queueBlock = qp.blocks[0] as MochyBlock.QueueBlock
        assertEquals("mochy", queueBlock.style)
        assertEquals(25, queueBlock.limit)
        assertEquals(1.08f, queueBlock.scale, 0.001f)
        assertEquals(1f, queueBlock.common.scale, 0.001f)
        assertEquals(0xFFEAEAEAL, queueBlock.colorArgb)
        assertEquals(0xFF39C5BBL, queueBlock.accentArgb)
        assertEquals(0x22FFFFFFL, queueBlock.rowFillArgb)
        assertEquals(16f, queueBlock.corner, 0.001f)
        assertTrue(queueBlock.showHeader)
        assertTrue(queueBlock.common.grow)

        // Variant 1 inherits both lyricsPage and queuePage (and volume flag from queuePage).
        val inherited = doc.players[1]
        assertEquals(primary.lyricsPage, inherited.lyricsPage)
        assertEquals(primary.queuePage, inherited.queuePage)
        assertTrue(inherited.usesLyricsTokens)
        assertTrue(inherited.usesVolumeOrDevice)

        // Variant 2 overrides lyricsPage while inheriting queuePage.
        val overridden = doc.players[2]
        assertNotNull(overridden.lyricsPage)
        assertEquals("blurredcover", overridden.lyricsPage!!.background.type)
        assertEquals("flow", (overridden.lyricsPage.blocks[0] as MochyBlock.LyricsBlock).style)
        assertEquals(0.9f, (overridden.lyricsPage.blocks[0] as MochyBlock.LyricsBlock).scale, 0.001f)
        assertEquals(primary.queuePage, overridden.queuePage)
    }

    @Test
    fun `DSL parser rejects surface blocks fail-closed inside lyricsPage and queuePage`() {
        val surfaceInLyrics =
            """
            {
              "id": "bad-lp",
              "name": "Bad Lyrics Page",
              "player": {
                "blocks": [ { "type": "title" } ],
                "lyricsPage": {
                  "blocks": [
                    { "type": "column", "blocks": [ { "type": "surface", "id": "gl" } ] }
                  ]
                }
              }
            }
            """.trimIndent()
        val lpDoc = MochySkinDslParser.parseJson("bad-lp", surfaceInLyrics)
        assertNotNull(lpDoc)
        assertEquals(0, lpDoc!!.players.size)
        assertEquals(1, lpDoc.rejectedSurfaceCount)

        val surfaceInQueue =
            """
            {
              "id": "bad-qp",
              "name": "Bad Queue Page",
              "player": {
                "blocks": [ { "type": "title" } ],
                "queuePage": {
                  "blocks": [
                    { "type": "queue", "style": "mochy" },
                    { "type": "surface" }
                  ]
                }
              }
            }
            """.trimIndent()
        val qpDoc = MochySkinDslParser.parseJson("bad-qp", surfaceInQueue)
        assertNotNull(qpDoc)
        assertEquals(0, qpDoc!!.players.size)
        assertEquals(1, qpDoc.rejectedSurfaceCount)

        val surfaceInLyricsHeader =
            """
            {
              "id": "bad-lp-hdr",
              "name": "Bad Lyrics Header",
              "player": {
                "blocks": [ { "type": "title" } ],
                "lyricsPage": {
                  "header": [ { "type": "surface" } ],
                  "blocks": [ { "type": "lyrics" } ]
                }
              }
            }
            """.trimIndent()
        val hdrDoc = MochySkinDslParser.parseJson("bad-lp-hdr", surfaceInLyricsHeader)
        assertNotNull(hdrDoc)
        assertEquals(0, hdrDoc!!.players.size)
        assertEquals(1, hdrDoc.rejectedSurfaceCount)
    }

    @Test
    fun `optional batch verification of real mochy zip and mochypck packs via system property`() {
        val listProp =
            (System.getProperty("vibra.test.mochyPacksList") ?: System.getenv("VIBRA_TEST_MOCHY_PACKS"))
                ?.takeIf { it.isNotBlank() }
        assumeTrue("External Mochy pack list not configured", listProp != null)
        val paths = listProp!!.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val tempRoot = Files.createTempDirectory("vibra_all_packs_verify").toFile()
        try {
            for (path in paths) {
                val file = File(path)
                assertTrue("Missing pack file: $path", file.isFile)
                val manifestPair =
                    file.inputStream().use { raw ->
                        java.util.zip.ZipInputStream(MochyArchiveStream.unwrap(raw)).use { zip ->
                            val entry =
                                generateSequence { zip.nextEntry }.take(256).firstOrNull { item ->
                                    val parts = item.name.trimStart('/').split('/')
                                    !item.isDirectory && parts.last() == "manifest.json" && parts.size <= 2 && parts.first() != "__MACOSX"
                                }
                            assertNotNull("manifest.json not found in ${file.name}", entry)
                            val root = entry!!.name.trimStart('/').removeSuffix("manifest.json")
                            zip.bufferedReader().readText() to root
                        }
                    }
                val (manifestJson, zipRoot) = manifestPair
                val parsed = HttpAddonManifest.parse(manifestJson)
                assertNotNull("Failed to parse manifest.json in ${file.name}", parsed)
                val (manifest, rawObj) = parsed!!
                val modId = manifest.resolvedId.ifBlank { file.nameWithoutExtension }

                if (manifest.resolvedCode != null) {
                    // Code pack (.mochypck / .zip with APK)
                    assertNotNull("Code pack ${file.name} must have primaryEntryClass or APK meta", manifest.primaryEntryClass)
                    assertTrue(
                        "Code pack ${file.name} must declare backend capabilities",
                        manifest.declaredCapabilities.isNotEmpty(),
                    )
                    println("PACK_OK [CODE] ${file.name} -> id=$modId code=${manifest.resolvedCode} caps=${manifest.declaredCapabilities} entry=${manifest.primaryEntryClass}")
                } else {
                    // Declarative player skin pack
                    val extracted =
                        file.inputStream().use { raw ->
                            MochySkinBundleStore.installFromZipStream(
                                skinsRootDir = tempRoot,
                                moduleId = modId,
                                zipStream = raw,
                                zipRoot = zipRoot,
                            )
                        }
                    assertNotNull("BundleStore extraction failed for ${file.name}", extracted)
                    val doc = MochySkinDslParser.parseJson(modId, manifestJson, extracted!!.bundleDir.path)
                    assertNotNull("DSL parse failed for ${file.name}", doc)
                    assertTrue("DSL must yield >=1 player for ${file.name}", doc!!.players.isNotEmpty())
                    val totalBlocks = doc.players.sumOf { it.blocks.size + it.headerBlocks.size }
                    assertTrue("DSL must parse non-empty blocks for ${file.name}", totalBlocks > 0)
                    val unknownTypes = collectUnknownBlockTypes(rawObj)
                    assertTrue(
                        "Found unknown/dropped block types in ${file.name}: $unknownTypes",
                        unknownTypes.isEmpty(),
                    )
                    val specs = app.vibra.modules.mochy.MochyPlayerSkinParser.parse(modId, manifest.name.ifBlank { modId }, manifest.author, rawObj)
                    assertTrue("Policy parser must yield >=1 skin for ${file.name}", specs.skins.isNotEmpty())
                    assertEquals("Policy & DSL player counts must match for ${file.name}", specs.skins.size, doc.players.size)
                    assertTrue("All specs must have hasDslLayout=true for ${file.name}", specs.skins.all { it.hasDslLayout })

                    val expectedSubPageIds = setOf("m0ch-y", "kanso", "purewave", "ditdot-pear-music")
                    if (modId.lowercase() in expectedSubPageIds) {
                        assertFalse("lyricsPage must not be ignored for $modId", "lyricsPage" in doc.ignoredFeatures)
                        assertFalse("queuePage must not be ignored for $modId", "queuePage" in doc.ignoredFeatures)
                        for (player in doc.players) {
                            assertNotNull("Expected non-null lyricsPage on ${player.skinId}", player.lyricsPage)
                            assertTrue(
                                "Expected non-empty lyricsPage blocks on ${player.skinId}",
                                player.lyricsPage!!.blocks.isNotEmpty(),
                            )
                            assertNotNull("Expected non-null queuePage on ${player.skinId}", player.queuePage)
                            assertTrue(
                                "Expected non-empty queuePage blocks on ${player.skinId}",
                                player.queuePage!!.blocks.isNotEmpty(),
                            )
                            assertTrue("Expected usesLyricsTokens=true on ${player.skinId}", player.usesLyricsTokens)
                        }
                    }

                    val agslFiles = extracted.extractedRelativePaths.filter { it.endsWith(".agsl") }
                    var validShaders = 0
                    var rejectedShaders = 0
                    for (rel in agslFiles) {
                        val src = File(extracted.bundleDir, rel).readText()
                        if (MochyAgslValidator.validate(src) is MochyAgslValidator.ValidationResult.Valid) {
                            validShaders++
                        } else {
                            rejectedShaders++
                        }
                    }
                    println(
                        "PACK_OK [SKIN] ${file.name} -> id=$modId players=${doc.players.size} " +
                            "headers=${doc.players.sumOf { it.headerBlocks.size }} blocks=${doc.players.sumOf { it.blocks.size }} " +
                            "lyricsPages=${doc.players.count { it.lyricsPage != null }}/${doc.players.size} " +
                            "queuePages=${doc.players.count { it.queuePage != null }}/${doc.players.size} " +
                            "bgLayers=${doc.players.map { it.background.layers.size }} " +
                            "shaders=$validShaders/${agslFiles.size} (rejected=$rejectedShaders)",
                    )
                }
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `universal Mochy DSL audit constructs parse without dropping properties`() {
        val manifest =
            """
            {
              "id": "audit-full",
              "name": "Audit Full",
              "styles": {
                ".glow": { "animate": { "keyframes": "kick", "clock": "bass" } }
              },
              "settings": [
                { "key": "coverShape", "label": "Cover", "type": "select", "default": "round", "options": ["round", "rounded"] },
                { "key": "glow", "label": "Glow", "type": "color", "default": "#39C5BB" }
              ],
              "players": [
                {
                  "id": "neon",
                  "name": "Neon Night",
                  "scale": "${'$'}playerScale",
                  "gap": 6,
                  "background": { "type": "gradient", "colors": ["cover", "played"] },
                  "menuStyle": { "layout": "grid", "columns": 3, "fill": ["#FF2C2C2E", "#FF272729"], "backdropBlur": 18, "glass": 22 },
                  "blocks": [
                    {
                      "type": "row",
                      "padding": 24,
                      "gap": 8,
                      "blocks": [
                        { "type": "cover", "class": "glow", "shape": "circle", "spin": true, "size": 0.24, "blur": 12.5, "media": "static", "aspect": 1.0, "bleed": true },
                        { "type": "path", "viewBox": "116.22 86.991", "height": 30.4, "d": "M 0 0 L 10 10", "fill": "#FFFFFF", "states": [{ "when": "!@hasPrev", "opacity": 0.36 }] },
                        { "type": "path", "viewBox": "0 0 100 100", "size": 52, "d": "M 0 0 L 50 50", "animate": [{ "keyframes": "travel", "clock": "progress" }, "pulse"] },
                        { "type": "controls", "size": 76, "style": "plain", "icon": "#FFFFFFFF" },
                        { "type": "image", "image": "icons/wave.png", "width": 19, "height": 12, "tint": "#E6FFFFFF", "blur": 6 },
                        { "type": "button", "toggleSetting": "bigLyrics", "openSheet": "sound", "padding": 4, "on": { "like": "pop" }, "off": { "like": { "keyframes": "unpop", "duration": 200 } } },
                        { "type": "visualizer", "style": "bars", "count": 24, "fill": 0.6, "color": "#D62FB0" }
                      ]
                    },
                    {
                      "type": "box",
                      "height": "100%",
                      "corner": 24,
                      "fill": "played",
                      "strokeColor": "#29FFFFFF",
                      "glass": { "blur": 18, "tint": "#10FFFFFF", "outline": true, "bleed": false, "shader": "r.agsl" },
                      "shadow": true,
                      "blocks": [
                        { "type": "title", "size": 20 },
                        { "type": "artist", "size": 15 },
                        { "type": "shape", "shape": "rect", "fill": "remaining", "glass": 28, "strokeColor": "#29FFFFFF" },
                        { "type": "progress", "style": "thick", "color": "${'$'}accentColor|#E6FFFFFF", "track": "chip", "times": true },
                        { "type": "lyrics", "style": "flow", "sung": "${'$'}accentColor|#FFFFFFFF", "textScale": "${'$'}lyricSize", "anchor": 0.45, "activeScale": 1.08, "pastOpacity": 0.35, "nextOpacity": 0.65, "edgeFade": true, "seek": true, "sweep": true }
                      ]
                    }
                  ],
                  "variants": [
                    { "id": "pink", "name": "Pink", "values": { "glow": "#FF5CA8" } },
                    { "id": "live", "name": "Live", "background": { "type": "liveCover", "media": ["video", "animated"], "fallback": { "type": "blurredCover", "blur": 20, "dim": 0.25 } } }
                  ]
                }
              ]
            }
            """.trimIndent()

        val doc = MochySkinDslParser.parseJson("audit-full", manifest)
        assertNotNull(doc)
        assertEquals(0, doc!!.rejectedSurfaceCount)
        assertEquals(2, doc.settings.size)
        assertEquals(listOf("round", "rounded"), doc.settings[0].options.map { it.value })
        assertEquals("color", doc.settings[1].rawType)

        // Parent + 2 nested variants inside players[0].
        assertEquals(3, doc.players.size)
        val neon = doc.players[0]
        assertEquals("playerScale", neon.scaleSettingKey)
        assertEquals(6f, neon.gap, 0.001f)
        assertEquals(listOf("cover", "played"), neon.background.layers[0].colorTokens)
        assertEquals(2, neon.menuStyle!!.fillColorsArgb.size)
        assertEquals(18f, neon.menuStyle.backdropBlur, 0.001f)
        assertEquals(22f, neon.menuStyle.glass, 0.001f)

        val row = neon.blocks[0] as MochyBlock.RowBlock
        assertEquals("1:1 Mochy Row ignores padding", 0f, row.padding, 0.001f)
        val cover = row.blocks[0] as MochyBlock.CoverBlock
        assertEquals(0.24f, cover.size!!, 0.001f)
        assertEquals(12.5f, cover.blur, 0.001f)
        assertTrue(cover.spin)
        assertTrue(cover.bleed)
        assertEquals(listOf("static"), cover.media)
        assertEquals("kick", cover.common.animate?.keyframesName)

        val path2 = row.blocks[1] as MochyBlock.PathBlock
        assertEquals(116.22f, path2.viewBoxWidth, 0.01f)
        assertEquals(86.991f, path2.viewBoxHeight, 0.01f)
        assertFalse(path2.hasExplicitSize)
        assertEquals(1, path2.common.states.size)
        assertEquals("!@hasPrev", path2.common.states[0].condition)

        val path4 = row.blocks[2] as MochyBlock.PathBlock
        assertEquals(100f, path4.viewBoxWidth, 0.01f)
        assertTrue(path4.hasExplicitSize)
        assertEquals(1, path4.common.animations.size)
        assertEquals("travel", path4.common.animations[0].keyframesName)
        assertEquals(1, path4.common.motions.size)
        assertEquals("pulse", path4.common.motions[0].kind)

        val controls = row.blocks[3] as MochyBlock.ControlsBlock
        assertEquals(76f, controls.size, 0.001f)
        assertNull("Omitted ControlsBlock color must stay null", controls.colorArgb)
        assertEquals(0xFFFFFFFFL, controls.iconColorArgb)

        val img = row.blocks[4] as MochyBlock.ImageBlock
        assertEquals(0xE6FFFFFFL, img.tintArgb)
        assertEquals(6f, img.blur, 0.001f)

        val btn = row.blocks[5] as MochyBlock.ButtonBlock
        assertEquals("bigLyrics", btn.common.toggleSetting)
        assertEquals("sound", btn.common.openSheet)
        assertEquals("1:1 Mochy Button ignores padding", 0f, btn.padding, 0.001f)
        assertEquals("pop", btn.common.onTriggers.single().keyframesName)
        assertEquals("unpop", btn.common.offTriggers.single().keyframesName)

        val viz = row.blocks[6] as MochyBlock.VisualizerBlock
        assertEquals(0.6f, viz.fillRatio, 0.001f)
        assertEquals(0xFFD62FB0L, viz.colorArgb)

        val box = neon.blocks[1] as MochyBlock.BoxBlock
        assertNull("Box height: '100%' must parse to null (1:1 Mochy numeric height)", box.common.height)
        assertFalse(box.common.fillHeight)
        assertEquals("played", box.fillToken)
        assertEquals("stroke must stay 0 when only strokeColor is present", 0f, box.stroke, 0.001f)
        assertTrue(box.shadow)
        assertEquals("r.agsl", box.glass?.shaderPath)
        assertEquals(18f, box.glass?.blur ?: 0f, 0.001f)

        val title = box.blocks[0] as MochyBlock.TextBlock
        val artist = box.blocks[1] as MochyBlock.TextBlock
        assertEquals(0xFFFFFFFFL, title.colorArgb)
        assertEquals(0xB3FFFFFFL, artist.colorArgb)

        val shape = box.blocks[2] as MochyBlock.ShapeBlock
        assertEquals("remaining", shape.fillToken)
        assertEquals(28f, shape.glass?.blur ?: 0f, 0.001f)
        assertEquals("Shape stroke must stay 0 when only strokeColor is present", 0f, shape.stroke, 0.001f)

        val progress = box.blocks[3] as MochyBlock.ProgressBlock
        assertEquals("\$accentColor|#E6FFFFFF", progress.colorToken)
        assertEquals("chip", progress.trackToken)

        val lyrics = box.blocks[4] as MochyBlock.LyricsBlock
        assertEquals("\$accentColor|#FFFFFFFF", lyrics.sungColorToken)
        assertEquals("lyricSize", lyrics.textScaleSettingKey)
        assertEquals(0.45f, lyrics.anchor, 0.001f)
        assertEquals(1.08f, lyrics.activeScale, 0.001f)
        assertEquals(0.35f, lyrics.pastOpacity, 0.001f)
        assertEquals(0.65f, lyrics.nextOpacity, 0.001f)
        assertTrue(lyrics.edgeFade)

        // Variant 1 inherits blocks and applies values override.
        val pink = doc.players[1]
        assertEquals("#FF5CA8", pink.defaultSettingOverrides["glow"])
        assertEquals(neon.blocks.size, pink.blocks.size)

        // Variant 2 parses liveCover fallback.
        val live = doc.players[2]
        assertEquals("livecover", live.background.layers[0].type)
        assertEquals("blurredcover", live.background.layers[0].fallbackType)
        assertEquals(20f, live.background.layers[0].fallbackBlurRadius, 0.001f)
    }

    @Test
    fun `condition evaluator supports new flags, tokens, and numeric slider comparisons`() {
        val ctx =
            MochyConditionContext(
                hasQueue = true,
                hasAbout = false,
                isSinging = true,
                settings = mapOf("cs" to "100.0", "cc" to "16.0", "wave" to "6"),
            )
        assertTrue(MochyConditionEvaluator.evaluate("@queue && !@about && @singing", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("cs=100", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("cc=16", ctx))
        assertFalse(MochyConditionEvaluator.evaluate("cs!=100", ctx))
        assertTrue(MochyConditionEvaluator.evaluate("wave>=6 && wave<=10", ctx))

        val tokens =
            MochyTokenValues(
                queueTitle = "Spigoli Mix",
                codec = "OPUS",
                sampleRateKhz = "48",
                bits = "24",
                year = "2020",
                genres = "Pop",
                about = "Roman artist",
                settings = mapOf("mood" to "😌"),
            )
        assertEquals(
            "Playing from Spigoli Mix | OPUS · 48 kHz · 24bit · 😌",
            MochyConditionEvaluator.interpolate("Playing from {queueTitle} | {codec} · {khz} kHz · {bits}bit · {\$mood}", tokens),
        )
    }

    @Test
    fun `parser applies Mochy defaults for progress times, single-color lyrics sweep, and sub-page padding`() {
        val manifest =
            """
            {
              "id": "defaults-check",
              "name": "Defaults Check",
              "player": {
                "blocks": [
                  { "type": "progress", "style": "thick", "color": "#D62FB0" },
                  { "type": "progress", "style": "thick", "color": "#8D8D8D", "times": false },
                  { "type": "lyrics", "height": 130, "size": 22, "color": "#8A1E7A" },
                  { "type": "lyrics", "height": 130, "size": 22, "color": "#73FFFFFF", "sung": "#FFFFFF" }
                ],
                "lyricsPage": {
                  "blocks": [ { "type": "lyrics", "style": "mochy" } ]
                },
                "queuePage": {
                  "padding": 0,
                  "blocks": [ { "type": "queue", "style": "mochy" } ]
                }
              }
            }
            """.trimIndent()

        val doc = MochySkinDslParser.parseJson("defaults-check", manifest)
        assertNotNull(doc)
        val player = doc!!.players.single()

        val progressDefault = player.blocks[0] as MochyBlock.ProgressBlock
        val progressExplicitFalse = player.blocks[1] as MochyBlock.ProgressBlock
        assertTrue("Omitted progress.times must default to true", progressDefault.showTimes)
        assertFalse("Explicit times:false must be honored", progressExplicitFalse.showTimes)

        val singleColorLyrics = player.blocks[2] as MochyBlock.LyricsBlock
        assertEquals(0xFF8A1E7AL, singleColorLyrics.sungColorArgb)
        assertEquals(0x6B8A1E7AL, singleColorLyrics.colorArgb)
        assertNull(singleColorLyrics.colorToken)

        val explicitSungLyrics = player.blocks[3] as MochyBlock.LyricsBlock
        assertEquals(0xFFFFFFFFL, explicitSungLyrics.sungColorArgb)
        assertEquals(0x73FFFFFFL, explicitSungLyrics.colorArgb)

        assertEquals(24f, player.lyricsPage!!.padding, 0.001f)
        assertEquals(0f, player.queuePage!!.padding, 0.001f)
    }

    @Test
    fun `universal DSL fixes cover double-equals repeatMode, position-total aliases, orphan separators, and inline animations`() {
        // == operator and @repeatMode aliases
        val repeatOff = MochyConditionContext(isRepeatAll = false, isRepeatOne = false)
        val repeatAll = MochyConditionContext(isRepeatAll = true, isRepeatOne = false)
        val repeatOne = MochyConditionContext(isRepeatAll = false, isRepeatOne = true)
        assertTrue(MochyConditionEvaluator.evaluate("@repeatMode == off", repeatOff))
        assertTrue(MochyConditionEvaluator.evaluate("@repeatMode == 0", repeatOff))
        assertTrue(MochyConditionEvaluator.evaluate("@repeatMode == 1", repeatAll))
        assertFalse(MochyConditionEvaluator.evaluate("@repeatMode == 1", repeatOne))
        assertTrue(MochyConditionEvaluator.evaluate("@repeatMode == 2", repeatOne))
        assertTrue(MochyConditionEvaluator.evaluate("@repeat_mode != off", repeatAll))

        // {position} / {current} / {total} aliases + orphan separator cleanup
        assertTrue(MochyConditionEvaluator.containsTimeToken("{position}"))
        assertTrue(MochyConditionEvaluator.containsTimeToken("{current}"))
        val tokensWithAlbum = MochyTokenValues(artist = "18K", album = "Una Bag", elapsed = "0:53", length = "4:16")
        val tokensEmptyAlbum = MochyTokenValues(artist = "18K", album = "", year = "2024", elapsed = "0:53", length = "4:16")
        assertEquals("0:53 / 4:16", MochyConditionEvaluator.interpolate("{position} / {total}", tokensWithAlbum))
        assertEquals("18K - Una Bag", MochyConditionEvaluator.interpolate("{artist} - {album}", tokensWithAlbum))
        assertEquals("18K", MochyConditionEvaluator.interpolate("{artist} - {album}", tokensEmptyAlbum))
        assertEquals("18K · 2024", MochyConditionEvaluator.interpolate("{artist} · {album} · {year}", tokensEmptyAlbum))
        assertEquals("• • •", MochyConditionEvaluator.interpolate("• • •", tokensEmptyAlbum))
        assertEquals("", MochyConditionEvaluator.interpolate("{album} - {genres}", tokensEmptyAlbum))

        // Parser: ProgressBlock/VolumeBlock defaults, thumb:false, box layout:row, ShaderBlock transparent fallback,
        // 0..1 keyframe stops, and inline from/to animations.
        val manifest =
            """
            {
              "id": "v35-universal",
              "name": "V35 Universal",
              "player": {
                "keyframes": {
                  "unitStops": {
                    "0": { "x": -100 },
                    "0.5": { "x": 0 },
                    "1": { "x": 100 }
                  }
                },
                "blocks": [
                  { "type": "box", "layout": "row", "blocks": [] },
                  { "type": "progress", "style": "line", "thumb": false },
                  { "type": "volume" },
                  { "type": "shader", "shader": "b.agsl" },
                  {
                    "type": "shape",
                    "shape": "circle",
                    "animate": { "clock": "progress", "from": { "x": -80 }, "to": { "x": 80 } }
                  }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("v35-universal", manifest)
        assertNotNull(doc)
        val player = doc!!.players.single()

        val unitKf = player.keyframes["unitstops"]
        assertNotNull(unitKf)
        assertEquals(listOf(0f, 0.5f, 1f), unitKf!!.stops.map { it.fraction })

        val box = player.blocks[0] as MochyBlock.BoxBlock
        assertEquals("row", box.direction)

        val progress = player.blocks[1] as MochyBlock.ProgressBlock
        assertEquals(0x38FFFFFFL, progress.trackArgb)
        assertFalse(progress.showThumb)

        val volume = player.blocks[2] as MochyBlock.VolumeBlock
        assertEquals(0xFFFFFFFFL, volume.colorArgb)
        assertEquals(0x38FFFFFFL, volume.trackArgb)

        val shader = player.blocks[3] as MochyBlock.ShaderBlock
        assertEquals(0x00000000L, shader.fallbackColorArgb)

        val shape = player.blocks[4] as MochyBlock.ShapeBlock
        val inlineAnim = shape.common.animate
        assertNotNull(inlineAnim)
        val inlineKf = inlineAnim!!.inlineKeyframes
        assertNotNull(inlineKf)
        assertEquals(-80f, MochyKeyframeSampler.sample(inlineKf!!, 0f).x, 0.001f)
        assertEquals(80f, MochyKeyframeSampler.sample(inlineKf, 1f).x, 0.001f)
    }

    @Test
    fun `Mochy 1to1 scaling supports nullable designWidth and 0_5 to 2_0 user scale range`() {
        // designWidth = null -> fit = 1f regardless of screen width.
        assertEquals(1f, resolveScaleFactor(null, 1f, null, 360f, emptyMap()), 0.001f)
        assertEquals(1.837f, resolveScaleFactor(null, 1f, "playerScale", 412f, mapOf("playerScale" to "1.837")), 0.001f)
        assertEquals(0.5f, resolveEffectiveUserScale(1f, "size", mapOf("size" to "0.5")), 0.001f)
        assertEquals(2.0f, resolveEffectiveUserScale(1f, "size", mapOf("size" to "2.0")), 0.001f)
        assertEquals(0.5f, resolveEffectiveUserScale(1f, "size", mapOf("size" to "0.2")), 0.001f)
        assertEquals(2.0f, resolveEffectiveUserScale(1f, "size", mapOf("size" to "3.0")), 0.001f)

        // designWidth = 392 on 412dp screen -> fit = 412/392.
        val expectedFit = 412f / 392f
        assertEquals(expectedFit, resolveScaleFactor(392f, 1f, null, 412f, emptyMap()), 0.001f)

        val manifest =
            """
            {
              "id": "nullable-dw",
              "name": "Nullable DW",
              "player": {
                "blocks": [
                  { "type": "box", "height": "100%", "blocks": [] },
                  { "type": "column", "blocks": [{ "type": "title" }] },
                  { "type": "row", "blocks": [{ "type": "artist" }] }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("nullable-dw", manifest)!!
        val player = doc.players.single()
        assertNull("Omitted designWidth must stay null", player.designWidth)
        assertEquals(24f, player.padding, 0.001f)

        val box = player.blocks[0] as MochyBlock.BoxBlock
        assertEquals(16f, box.padding, 0.001f)
        assertEquals(8f, box.gap, 0.001f)
        assertEquals(22f, box.corner, 0.001f)
        assertNull(box.common.height)
        assertFalse(box.common.fillHeight)

        val col = player.blocks[1] as MochyBlock.ColumnBlock
        assertEquals(12f, col.gap, 0.001f)
        val row = player.blocks[2] as MochyBlock.RowBlock
        assertEquals(12f, row.gap, 0.001f)
    }

    @Test
    fun `fillsColumn strictly matches Scroll, MochyLyrics, and MochyQueue with null height only`() {
        assertTrue(fillsColumn(MochyBlock.ScrollBlock(common = MochyBlockCommon(), blocks = emptyList())))
        assertFalse(fillsColumn(MochyBlock.ScrollBlock(common = MochyBlockCommon(height = 200f), blocks = emptyList())))

        assertTrue(fillsColumn(MochyBlock.LyricsBlock(common = MochyBlockCommon(), style = "mochy")))
        assertTrue(fillsColumn(MochyBlock.LyricsBlock(common = MochyBlockCommon(), style = "page")))
        assertTrue(fillsColumn(MochyBlock.LyricsBlock(common = MochyBlockCommon(), style = "full")))
        assertFalse(fillsColumn(MochyBlock.LyricsBlock(common = MochyBlockCommon(height = 300f), style = "mochy")))
        assertFalse(fillsColumn(MochyBlock.LyricsBlock(common = MochyBlockCommon(), style = "custom")))
        assertFalse(fillsColumn(MochyBlock.LyricsBlock(common = MochyBlockCommon(), style = "flow")))

        assertTrue(fillsColumn(MochyBlock.QueueBlock(common = MochyBlockCommon(), style = "mochy")))
        assertTrue(fillsColumn(MochyBlock.QueueBlock(common = MochyBlockCommon(), style = "page")))
        assertTrue(fillsColumn(MochyBlock.QueueBlock(common = MochyBlockCommon(), style = "full")))
        assertFalse(fillsColumn(MochyBlock.QueueBlock(common = MochyBlockCommon(height = 240f), style = "mochy")))
        assertFalse(fillsColumn(MochyBlock.QueueBlock(common = MochyBlockCommon(), style = "default")))

        // Never propagated to ColumnBlock or BoxBlock!
        assertFalse(
            fillsColumn(
                MochyBlock.ColumnBlock(
                    common = MochyBlockCommon(),
                    blocks = listOf(MochyBlock.LyricsBlock(common = MochyBlockCommon(), style = "mochy")),
                ),
            ),
        )
        assertFalse(fillsColumn(MochyBlock.BoxBlock(common = MochyBlockCommon(), blocks = emptyList())))
    }

    @Test
    fun `all 58 ButtonKind and 24 SheetKind resolve cleanly and map to non-zero Solar Icons`() {
        assertEquals(58, MochyButtonKind.entries.size)
        assertEquals(24, MochySheetKind.entries.size)

        for (kind in MochyButtonKind.entries) {
            if (kind == MochyButtonKind.Play) {
                // 1:1 Mochy-Music SkinPlayerParser: "play" aliases PlayPause; "forceplay"/"resume" map to Play.
                assertEquals(MochyButtonKind.PlayPause, MochySkinDslParser.resolveButtonKind("play"))
                assertEquals(MochyButtonKind.Play, MochySkinDslParser.resolveButtonKind("forceplay"))
                assertEquals(MochyButtonKind.Play, MochySkinDslParser.resolveButtonKind("resume"))
            } else {
                assertEquals(kind, MochySkinDslParser.resolveButtonKind(kind.name))
                assertEquals(kind, MochySkinDslParser.resolveButtonKind(kind.name.lowercase()))
            }
            val iconOff = solarIconForButton(kind, active = false, isRepeatOne = false)
            val iconOn = solarIconForButton(kind, active = true, isRepeatOne = true)
            assertTrue("Expected non-zero Solar icon for $kind", iconOff != 0 && iconOn != 0)
        }
        // Regression: Repeat must NEVER fall back to MenuDots!
        assertEquals(VibraIcons.Repeat, solarIconForButton(MochyButtonKind.Repeat, active = false, isRepeatOne = false))
        assertEquals(VibraIcons.RepeatOne, solarIconForButton(MochyButtonKind.Repeat, active = true, isRepeatOne = true))
        assertEquals(MochyButtonKind.AddToPlaylist, MochySkinDslParser.resolveButtonKind("add_to_playlist"))
        assertEquals(MochyButtonKind.SleepTimer, MochySkinDslParser.resolveButtonKind("sleep-timer"))
        assertEquals(MochyButtonKind.CreatePlaylist, MochySkinDslParser.resolveButtonKind("create_playlist"))

        for (sheet in MochySheetKind.entries) {
            assertEquals(sheet, MochySkinDslParser.resolveSheetKind(sheet.name))
            val icon = solarIconForSheet(sheet)
            assertTrue("Expected non-zero Solar icon for sheet $sheet", icon != 0)
        }
        assertEquals(MochySheetKind.ModulePage, MochySkinDslParser.resolveSheetKind("page:kanso-player-customization"))
        assertEquals(MochySheetKind.Speed, MochySkinDslParser.resolveSheetKind("playback_speed"))
        assertEquals(MochySheetKind.CreatePlaylist, MochySkinDslParser.resolveSheetKind("new-playlist"))
    }

    @Test
    fun `TimeBlock, BlurBlock, Progress zero-thumb, Cover bleed-fadeBottom, and DslFlyingCover threshold`() {
        val manifest =
            """
            {
              "id": "blocks-v2",
              "name": "Blocks V2",
              "player": {
                "blocks": [
                  { "type": "time", "show": "elapsed", "size": 12, "color": "#FFFFFF" },
                  { "type": "time", "show": "remaining" },
                  { "type": "time", "show": "length" },
                  { "type": "progress", "style": "line" },
                  { "type": "progress", "style": "interactive", "times": false },
                  { "type": "cover", "fadeBottom": true, "scale": 1.58, "y": -112 },
                  { "type": "cover", "bleed": false, "scale": 1.08, "y": 0 },
                  { "type": "blur", "radius": 28, "direction": "topToBottom", "ramp": 0.7, "colors": ["#22000000", "#88000000"], "corner": 16, "height": 120 },
                  { "type": "lyrics", "style": "custom", "anchor": 0.35, "past": { "opacity": 0.25, "scale": 0.9 }, "next": { "opacity": 0.5 } },
                  { "type": "lyrics", "style": "flow" },
                  { "type": "lyrics", "style": "terminal" }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("blocks-v2", manifest)!!
        val blocks = doc.players.single().blocks

        val tElapsed = blocks[0] as MochyBlock.TimeBlock
        val tRem = blocks[1] as MochyBlock.TimeBlock
        val tLen = blocks[2] as MochyBlock.TimeBlock
        assertEquals("elapsed", tElapsed.show)
        assertEquals("remaining", tRem.show)
        assertEquals("length", tLen.show)

        val progLine = blocks[3] as MochyBlock.ProgressBlock
        val progInteractive = blocks[4] as MochyBlock.ProgressBlock
        assertFalse("Progress must never draw an automatic round thumb", progLine.showThumb)
        assertTrue(progLine.showTimes)
        assertEquals("thin", progInteractive.style)
        assertFalse(progInteractive.showTimes)

        val coverEdge = blocks[5] as MochyBlock.CoverBlock
        val coverStd = blocks[6] as MochyBlock.CoverBlock
        assertTrue("fadeBottom must parse as bleed=true", coverEdge.bleed)
        assertFalse("Edge-to-Edge cover must opt out of DslFlyingCover", shouldUseDslFlyingCover(coverEdge))
        assertTrue("Standard 1.08x cover must keep DslFlyingCover", shouldUseDslFlyingCover(coverStd))

        val blurBlock = blocks[7] as MochyBlock.BlurBlock
        assertEquals(28f, blurBlock.radius, 0.001f)
        assertEquals("topToBottom", blurBlock.direction)
        assertEquals(0.7f, blurBlock.ramp, 0.001f)
        assertEquals(2, blurBlock.colorsArgb.size)
        assertEquals(120f, blurBlock.common.height!!, 0.001f)

        val customLyrics = blocks[8] as MochyBlock.LyricsBlock
        assertEquals(260f, customLyrics.common.height!!, 0.001f)
        assertEquals(0.25f, customLyrics.pastPose[MochyPoseProp.Opacity]!!, 0.001f)
        assertEquals(0.9f, customLyrics.pastPose[MochyPoseProp.Scale]!!, 0.001f)

        val flowLyrics = blocks[9] as MochyBlock.LyricsBlock
        assertEquals(72f, flowLyrics.common.height!!, 0.001f)
        assertFalse("Flow lyrics default seek/userScrollEnabled must be false", flowLyrics.seekable)

        val terminalLyrics = blocks[10] as MochyBlock.LyricsBlock
        assertEquals(360f, terminalLyrics.common.height!!, 0.001f)
        assertTrue("Terminal lyrics default seek/userScrollEnabled must be true", terminalLyrics.seekable)
    }

    @Test
    fun `SkinAnimationParser supports array and map keyframes, neutral endpoints, map states, easings, and key-merge`() {
        val manifest =
            """
            {
              "id": "anim-v2",
              "name": "Anim V2",
              "player": {
                "styles": {
                  ".base": { "corner": 14 }
                },
                "keyframes": {
                  "arrKf": [
                    { "at": 50, "scale": 1.2, "x": 10 }
                  ],
                  "mapKf": {
                    "from": { "opacity": 0.2 },
                    "to": { "opacity": 1.0 }
                  }
                },
                "blocks": [
                  {
                    "type": "box",
                    "class": "base",
                    "states": {
                      "!@landscape": { "opacity": 0.5, "scaleX": 0.9, "rotateY": 15 }
                    },
                    "animate": { "keyframes": "arrKf", "clock": "progress", "repeat": "pingpong", "easing": "cubic-bezier(0.2, 0.8, 0.2, 1)" },
                    "enter": { "keyframes": "mapKf", "duration": 500 },
                    "blocks": []
                  }
                ],
                "lyricsPage": {
                  "keyframes": {
                    "localKf": [{ "at": 0, "y": 20 }, { "at": 100, "y": 0 }]
                  },
                  "blocks": [
                    { "type": "lyrics", "style": "mochy", "enter": { "keyframes": "localKf", "duration": 400 } }
                  ]
                },
                "variants": [
                  {
                    "id": "v2",
                    "name": "Variant 2",
                    "styles": { ".extra": { "padding": 20 } },
                    "keyframes": { "varKf": { "0%": { "x": 0 }, "100%": { "x": 40 } } }
                  }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("anim-v2", manifest)!!
        val primary = doc.players[0]
        val arrKf = primary.keyframes["arrkf"]!!
        val mapKf = primary.keyframes["mapkf"]!!

        // Auto-completed neutral endpoints (0 -> 1.0, 0.5 -> 1.2, 1.0 -> 1.0).
        val poseStart = MochyPoseSum()
        MochyKeyframeSampler.addToPose(arrKf, 0f, "linear", poseStart)
        assertEquals(1f, poseStart.scaleX, 0.001f)
        assertEquals(0f, poseStart.x, 0.001f)

        val poseMid = MochyPoseSum()
        MochyKeyframeSampler.addToPose(arrKf, 0.5f, "linear", poseMid)
        assertEquals(1.2f, poseMid.scaleX, 0.001f)
        assertEquals(10f, poseMid.x, 0.001f)

        val poseEnd = MochyPoseSum()
        MochyKeyframeSampler.addToPose(arrKf, 1f, "linear", poseEnd)
        assertEquals(1f, poseEnd.scaleX, 0.001f)
        assertEquals(0f, poseEnd.x, 0.001f)

        assertEquals(0.2f, MochyKeyframeSampler.sample(mapKf, 0f).opacity, 0.001f)
        assertEquals(1.0f, MochyKeyframeSampler.sample(mapKf, 1f).opacity, 0.001f)

        // Easings: cubic-bezier & steps(4) & pingpong timeline.
        val stepEasing = MochyKeyframeSampler.resolveEasing("steps(4)")
        assertEquals(0f, stepEasing.transform(0.2f), 0.001f)
        assertEquals(0.25f, stepEasing.transform(0.3f), 0.001f)
        assertEquals(1f, stepEasing.transform(1f), 0.001f)

        val bezierEasing = MochyKeyframeSampler.resolveEasing("cubic-bezier(0.2, 0.8, 0.2, 1)")
        assertTrue(bezierEasing.transform(0.5f) > 0.5f)

        assertEquals(0.5f, MochyKeyframeSampler.timelinePosition(500f, 1000, 0, "pingpong"), 0.001f)
        assertEquals(0.5f, MochyKeyframeSampler.timelinePosition(1500f, 1000, 0, "pingpong"), 0.001f)

        // Key-merged styles & keyframes in lyricsPage and variants.
        val lp = primary.lyricsPage!!
        assertTrue("arrkf" in lp.keyframes && "localkf" in lp.keyframes)
        val variant = doc.players[1]
        assertTrue("arrkf" in variant.keyframes && "varkf" in variant.keyframes)
        assertTrue("base" in variant.styles && "extra" in variant.styles)
    }

    @Test
    fun `Kanso menu routing, PearMusic gradient menuStyle, MikuPixel sheets, and extended tokens`() {
        val manifest =
            """
            {
              "id": "packs-v2",
              "name": "Packs V2",
              "sheets": {
                "sound": {
                  "look": "own",
                  "height": 0.55,
                  "corner": 32,
                  "blocks": [{ "type": "volume", "style": "pill" }]
                }
              },
              "player": {
                "menuButton": "hidden",
                "menuStyle": { "layout": "grid", "columns": 3, "fill": ["#FF2C2C2E", "#FF272729"] },
                "menu": [
                  { "title": "Customize Kanso Player", "page": "kanso-player-customization", "icon": "images/kanso.png" },
                  { "title": "Repeat", "action": "repeat" }
                ],
                "blocks": [
                  { "type": "button", "action": "menu", "y": -40, "size": 40 },
                  { "type": "bottomBar", "style": "pills" }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("packs-v2", manifest)!!
        val player = doc.players.single()
        assertEquals("hidden", player.menuButtonSpec.side)
        assertEquals("grid", player.menuStyle!!.layout)
        assertEquals(3, player.menuStyle.columns)
        assertEquals(listOf(0xFF2C2C2EL, 0xFF272729L), player.menuStyle.fillColorsArgb)
        assertEquals("kanso-player-customization", player.menu[0].page)
        assertTrue("sound" in doc.sheets)
        assertEquals(0.55f, doc.sheets["sound"]!!.heightFraction!!, 0.001f)

        var menuOpened = false
        var customiseOpened = false
        var sheetOpened: String? = null
        val actions =
            MochySkinActions(
                onPlayPause = {},
                onNext = {},
                onPrevious = {},
                onLike = {},
                onShuffle = {},
                onRepeat = {},
                onLyrics = {},
                onQueue = {},
                onAddToPlaylist = {},
                onSleepTimer = {},
                onDownload = {},
                onShare = {},
                onSongDetails = {},
                onAlbum = {},
                onMenu = { menuOpened = true },
                onCustomise = { customiseOpened = true },
                onEqualizer = {},
                onOutput = {},
                onClose = {},
                onSeekTo = {},
                onVolumeChange = {},
                onToggleSetting = {},
                onOpenCustomSheet = { sheetOpened = it },
            )
        dispatchMochyInteraction("menu", null, null, actions, haptics = null)
        dispatchMochyInteraction(null, null, null, actions, haptics = null, page = "kanso-player-customization")
        dispatchMochyInteraction(null, null, null, actions, haptics = null, openSheet = "sound")
        assertTrue("action: menu must open menu overlay even with menuButton=hidden", menuOpened)
        assertTrue("page: kanso-player-customization must open customise sheet", customiseOpened)
        assertEquals("sound", sheetOpened)

        // Extended tokens: {prevLine}, {translation}, {word}, {queue}, {queueLeft}, {next2}, {next2Artist}.
        val tokens =
            MochyTokenValues(
                prevLine = "Old line",
                line = "Current line",
                nextLine = "Next line",
                translation = "Linea tradotta",
                word = "Current",
                queuePosition = "2",
                queueSize = "5",
                queueLeft = "3",
                upcomingTracks =
                    listOf(
                        MochyTokenTrack("Song A", "Artist A", "3:10"),
                        MochyTokenTrack("Song B", "Artist B", "4:05"),
                    ),
            )
        assertEquals(
            "Old line | Linea tradotta | Current | 2 / 5 (3) | Song B - Artist B (4:05)",
            MochyConditionEvaluator.interpolate(
                "{prevLine} | {translation} | {word} | {queue} ({queueLeft}) | {next2} - {next2Artist} ({next2Length})",
                tokens,
            ),
        )

        // isMochyTargetActive parity (rememberTargetOn).
        val snap =
            MochyRuntimeSnapshot(
                trackId = "t1",
                title = "T",
                artist = "A",
                album = "Al",
                artworkUrl = null,
                isPlaying = true,
                isLiked = true,
                isShuffle = false,
                isRepeatAll = false,
                isRepeatOne = true,
                hasNext = true,
                hasPrevious = true,
                queuePosition = 1,
                queueSize = 2,
                upcoming = emptyList(),
                codec = "FLAC",
                kbps = "900",
                isLossless = true,
                deviceName = "Speaker",
                volumeFraction = 0.5f,
                volumePercent = 50,
                inLibrary = true,
            )
        assertTrue(isMochyTargetActive("repeat", null, null, null, null, snap, emptyMap()))
        assertTrue(isMochyTargetActive("library", null, null, null, null, snap, emptyMap()))
        assertTrue(isMochyTargetActive(null, null, "glow", null, null, snap, mapOf("glow" to "true")))
        assertTrue(isMochyTargetActive(null, null, null, "tab", "lyrics", snap, mapOf("tab" to "lyrics")))
    }

    @Test
    fun `Piano v3 raw variant styles cascade, substyles, player-before-players, glass outline, tones, codec, and actions`() {
        val manifest =
            """
            {
              "id": "v3-parity",
              "name": "V3 Parity",
              "settings": [
                { "key": "glow", "label": "Glow", "type": "color", "default": "#39C5BB" },
                { "key": "customHex", "label": "Custom Color", "type": "text", "default": "#FF2E93" }
              ],
              "player": {
                "name": "Primary Custom Name",
                "styles": {
                  ".card": { "corner": 14, "fill": "#112233" }
                },
                "menuButton": { "side": "end", "color": "accent", "fill": "chip", "stroke": 1, "strokeColor": "inkSoft" },
                "menuStyle": {
                  "layout": "stack",
                  "size": 46,
                  "glass": true,
                  "labelFill": "#88000000",
                  "triggerIcon": "images/trigger.png"
                },
                "menu": [
                  { "title": "Quick Hub", "sheetPage": "quick-hub", "accent": "accent" }
                ],
                "blocks": [
                  { "type": "box", "class": "card", "glass": 24, "strokeColor": "#33FFFFFF", "blocks": [
                    { "type": "title", "lineHeight": 1.25 },
                    { "type": "time", "show": "elapsed" }
                  ] },
                  { "type": "button", "action": "like", "color": "ink", "tint": "accent", "fill": "#00000000", "transition": { "duration": 250, "easing": "spring" } },
                  { "type": "controls", "size": 52, "color": "played", "icon": "ink" },
                  { "type": "shape", "shape": "rect", "colors": ["#FF0000", "accent"], "height": 4 },
                  { "type": "lyrics", "style": "custom" }
                ],
                "substyles": [
                  {
                    "styles": { ".card": { "corner": 28, "fill": "#445566" } }
                  }
                ]
              },
              "players": [
                { "id": "second", "name": "Second Player", "blocks": [{ "type": "title" }] }
              ]
            }
            """.trimIndent()

        val doc = MochySkinDslParser.parseJson("v3-parity", manifest)!!
        val jsonObj = kotlinx.serialization.json.Json.parseToJsonElement(manifest) as kotlinx.serialization.json.JsonObject
        val policy = MochyPlayerSkinParser.parse("v3-parity", "V3 Parity", null, jsonObj)

        // player comes BEFORE players, substyles works, and skinId matches 1:1 between DSL and Policy parsers!
        assertEquals(3, doc.players.size)
        assertEquals(policy.skins.map { it.id }, doc.players.map { it.skinId })
        assertEquals("Primary Custom Name", doc.players[0].name)
        assertEquals("Primary Custom Name 2", doc.players[1].name)
        assertEquals("Second Player", doc.players[2].name)

        // Settings COLOR & TEXT kinds parsed distinctly.
        assertEquals(MochySkinSettingKind.COLOR, doc.settings[0].kind)
        assertEquals(MochySkinSettingKind.TEXT, doc.settings[1].kind)

        // Raw JSON merge: variant's overridden .card style re-cascades into inherited BoxBlock!
        val primaryBox = doc.players[0].blocks[0] as MochyBlock.BoxBlock
        val variantBox = doc.players[1].blocks[0] as MochyBlock.BoxBlock
        assertEquals(14f, primaryBox.corner, 0.001f)
        assertEquals(0xFF112233L, primaryBox.fillArgb)
        assertEquals(28f, variantBox.corner, 0.001f)
        assertEquals(0xFF445566L, variantBox.fillArgb)

        // Glass default outline = false, stroke not inferred from strokeColor.
        assertFalse(primaryBox.glass!!.outline)
        assertEquals(0f, primaryBox.stroke, 0.001f)

        // TextBlock / TimeBlock / LyricsBlock nullable align & lineHeightEm.
        val titleBlock = primaryBox.blocks[0] as MochyBlock.TextBlock
        val timeBlock = primaryBox.blocks[1] as MochyBlock.TimeBlock
        assertNull(titleBlock.textAlign)
        assertEquals(1.25f, titleBlock.lineHeightEm, 0.001f)
        assertNull(timeBlock.textAlign)
        val customLyrics = doc.players[0].blocks[4] as MochyBlock.LyricsBlock
        assertNull(customLyrics.textAlign)

        // ButtonBlock color vs tint + spring transition + explicit transparent fill preserved.
        val btn = doc.players[0].blocks[1] as MochyBlock.ButtonBlock
        assertEquals("ink", btn.colorToken)
        assertEquals("accent", btn.tintToken)
        assertEquals(0x00000000L, btn.fillArgb)
        assertTrue(btn.common.transition!!.spring)

        // ControlsBlock color (fill) vs icon (glyph tint).
        val ctrl = doc.players[0].blocks[2] as MochyBlock.ControlsBlock
        assertEquals("played", ctrl.colorToken)
        assertEquals("ink", ctrl.iconColorToken)

        // ShapeBlock multi-color tokens.
        val shape = doc.players[0].blocks[3] as MochyBlock.ShapeBlock
        assertEquals(listOf("#FF0000", "accent"), shape.colorTokens)

        // MenuButtonSpec tokens, MenuStyle glass=true/itemSize/labelFill/triggerIcon, MenuItem accentToken.
        val mb = doc.players[0].menuButtonSpec
        assertEquals("accent", mb.colorToken)
        assertEquals("chip", mb.fillToken)
        assertEquals("inksoft", mb.strokeColorToken)
        val ms = doc.players[0].menuStyle!!
        assertEquals(46f, ms.itemSize!!, 0.001f)
        assertEquals(24f, ms.glass, 0.001f)
        assertEquals(0x88000000L, ms.labelFillArgb)
        assertEquals("images/trigger.png", ms.triggerIconPath)
        assertEquals("accent", doc.players[0].menu[0].accentToken)

        // HSL StyleTones exactness.
        val tones = computeMochyStyleTones(Color(0xFF39C5BB))
        assertEquals(Color(0xFFF1ECEC), tones.ink)
        assertEquals(0.62f, tones.inkSoft.alpha, 0.01f)
        assertEquals(0.22f, tones.chip.alpha, 0.01f)
        assertTrue("played tone (L=0.45) must be brighter than remaining (L=0.30)", tones.played.green > tones.remaining.green)

        // Codec normalization.
        assertEquals("AAC", normalizeMochyCodec("mp4a.40.2", isLossless = false))
        assertEquals("AAC", normalizeMochyCodec("audio/mp4a-latm", isLossless = false))
        assertEquals("OPUS", normalizeMochyCodec("audio/opus", isLossless = false))
        assertEquals("FLAC", normalizeMochyCodec("audio/flac", isLossless = true))
        assertEquals("OPUS", normalizeMochyCodec(null, isLossless = false))
        assertEquals("FLAC", normalizeMochyCodec(null, isLossless = true))

        // Dynamic {prevCover} token.
        val snap =
            MochyRuntimeSnapshot(
                trackId = "t2",
                title = "Now",
                artist = "Art",
                album = "Alb",
                artworkUrl = "https://img/now",
                isPlaying = true,
                isLiked = false,
                isShuffle = false,
                isRepeatAll = false,
                isRepeatOne = false,
                hasNext = true,
                hasPrevious = true,
                queuePosition = 2,
                queueSize = 3,
                prevArtworkUrl = "https://img/prev",
                upcoming = emptyList(),
                codec = "AAC",
                kbps = "128",
                isLossless = false,
                deviceName = "Speaker",
                volumeFraction = 0.5f,
                volumePercent = 50,
            )
        assertEquals("https://img/prev", resolveDynamicImageToken("{prevCover}", snap))
        assertEquals("https://img/now", resolveDynamicImageToken("{cover}", snap))

        // Easing fallback FastOutSlowInEasing vs explicit linear.
        assertEquals(FastOutSlowInEasing, MochyKeyframeSampler.resolveEasing(null))
        assertEquals(FastOutSlowInEasing, MochyKeyframeSampler.resolveEasing("unknown-curve"))
        assertEquals(LinearEasing, MochyKeyframeSampler.resolveEasing("linear"))

        // Speed & Rotate action dispatch + LyricsOptions routing.
        var speedCount = 0
        var rotateCount = 0
        var lyricsOptCount = 0
        val actions =
            MochySkinActions(
                onPlayPause = {},
                onNext = {},
                onPrevious = {},
                onLike = {},
                onShuffle = {},
                onRepeat = {},
                onLyrics = {},
                onLyricsOptions = { lyricsOptCount++ },
                onQueue = {},
                onAddToPlaylist = {},
                onSleepTimer = {},
                onDownload = {},
                onShare = {},
                onSongDetails = {},
                onAlbum = {},
                onMenu = {},
                onCustomise = {},
                onEqualizer = {},
                onSpeed = { speedCount++ },
                onOutput = {},
                onRotate = { rotateCount++ },
                onClose = {},
                onSeekTo = {},
                onVolumeChange = {},
                onToggleSetting = {},
            )
        dispatchMochyInteraction("speed", null, null, actions)
        dispatchMochyInteraction(null, "speed", null, actions)
        dispatchMochyInteraction("rotate", null, null, actions)
        dispatchMochyInteraction("lyricsOffset", null, null, actions)
        assertEquals(2, speedCount)
        assertEquals(1, rotateCount)
        assertEquals(1, lyricsOptCount)
    }

    @Test
    fun `slider setting snap and format honor fractional and multi-integer steps`() {
        // Pear Music `cs`: 85..110 step 2.5 (when: cs=85, cs=87.5, ..., cs=102.5, ..., cs=110)
        val csSnapped = snapSliderSettingValue(102.3f, 85f, 110f, 2.5f)
        assertEquals(102.5f, csSnapped, 0.0001f)
        assertEquals("102.5", formatSliderSettingValue(csSnapped, 2.5f))
        val csWhole = snapSliderSettingValue(100.1f, 85f, 110f, 2.5f)
        assertEquals(100f, csWhole, 0.0001f)
        assertEquals("100", formatSliderSettingValue(csWhole, 2.5f))

        // Pear Music `cc`: 0..40 step 2 (when: cc=0, cc=2, ..., cc=40)
        val ccSnapped = snapSliderSettingValue(17.4f, 0f, 40f, 2f)
        assertEquals(18f, ccSnapped, 0.0001f)
        assertEquals("18", formatSliderSettingValue(ccSnapped, 2f))

        // Pear Music `size`: 0.5..2 step 0.05
        val sizeSnapped = snapSliderSettingValue(1.06f, 0.5f, 2f, 0.05f)
        assertEquals(1.05f, sizeSnapped, 0.0001f)
        assertEquals("1.05", formatSliderSettingValue(sizeSnapped, 0.05f))
        assertEquals("1", formatSliderSettingValue(snapSliderSettingValue(1.01f, 0.5f, 2f, 0.05f), 0.05f))

        // Kanso `playerScale`: 0.8..1.837 step 0.001
        val kansoMax = snapSliderSettingValue(1.837f, 0.8f, 1.837f, 0.001f)
        assertEquals("1.837", formatSliderSettingValue(kansoMax, 0.001f))
    }

    @Test
    fun `AGSL validator wraps main with premultiplied alpha guard preserving color uniforms`() {
        val seekLikeShader =
            """
            // straight-alpha seekbar like Kanso shaders/seek.agsl
            uniform float2 size;
            uniform float progress;
            layout(color) uniform half4 played;
            half4 main(float2 p) {
                return half4(played.rgb, 0.0);
            }
            """.trimIndent()
        val result = MochyAgslValidator.validate(seekLikeShader)
        assertTrue("Expected Valid, got $result", result is MochyAgslValidator.ValidationResult.Valid)
        val valid = result as MochyAgslValidator.ValidationResult.Valid
        assertTrue("Must rename user main", "_vibra_user_main(float2 p)" in valid.sanitizedSource)
        assertTrue("Must emit premultiply guard main", "half4 main(float2 _vp)" in valid.sanitizedSource)
        assertTrue("Must preserve layout(color) uniform", "layout(color) uniform half4 played;" in valid.sanitizedSource)
    }

    @Test
    fun `AGSL validator rejects float and half ULP stagnation loops and call graph bypasses`() {
        val floatUlpLoop =
            """
            half4 main(float2 p) {
                float s = 0.0;
                for (float i = 16777216.0; i < 16777218.0; i += 0.5) { s += 0.01; }
                return half4(s, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(floatUlpLoop) is MochyAgslValidator.ValidationResult.Rejected)

        val halfUlpLoop =
            """
            half4 main(float2 p) {
                float s = 0.0;
                for (half i = 2048.0; i < 2050.0; i += 0.5) { s += 0.01; }
                return half4(s, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(halfUlpLoop) is MochyAgslValidator.ValidationResult.Rejected)

        val structReturnBypass =
            """
            struct S { float a; };
            S heavy(float x) {
                float s = x;
                for (int j = 0; j < 64; j++) { s += 0.01; }
                return S(s);
            }
            half4 main(float2 p) {
                float acc = 0.0;
                for (int i = 0; i < 8; i++) { acc += heavy(p.x).a; }
                return half4(acc, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(structReturnBypass) is MochyAgslValidator.ValidationResult.Rejected)

        val overloadBypass =
            """
            float f(float x) {
                float s = x;
                for (int j = 0; j < 64; j++) { s += 0.01; }
                return s;
            }
            float f(float x, float y) { return x + y; }
            half4 main(float2 p) {
                float acc = 0.0;
                for (int i = 0; i < 8; i++) { acc += f(p.x); }
                return half4(acc, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(overloadBypass) is MochyAgslValidator.ValidationResult.Rejected)

        val dagFanoutBypass =
            """
            float a(float x) { float s = x; for (int i = 0; i < 64; i++) { s += 0.01; } return s; }
            float b(float x) { return a(x) + a(x) + a(x) + a(x); }
            float c(float x) { return b(x) + b(x); }
            half4 main(float2 p) { return half4(c(p.x), 0.0, 0.0, 1.0); }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(dagFanoutBypass) is MochyAgslValidator.ValidationResult.Rejected)
    }

    @Test
    fun `hostile audit fixes cover truncated look fallback, malformed slider, settings hydration merge, circle shape, and shader color tokens`() {
        // 1. Fail-closed: truncated deep tree with surface hidden past depth cap must NOT emit :look fallback
        var nested = """{"type":"surface","blocks":[]}"""
        repeat(14) { nested = """{"type":"box","blocks":[$nested]}""" }
        val truncManifest =
            """
            {
              "id": "trunc-surface",
              "name": "Trunc Surface",
              "look": { "accentColor": "#FF6B35" },
              "player": { "blocks": [$nested] }
            }
            """.trimIndent()
        val truncRoot = kotlinx.serialization.json.Json.parseToJsonElement(truncManifest) as kotlinx.serialization.json.JsonObject
        val truncParsed = MochyPlayerSkinParser.parse("trunc-surface", "Trunc Surface", null, truncRoot)
        assertTrue("Truncated manifest must not emit look fallback", truncParsed.skins.isEmpty())
        assertTrue("truncated" in truncParsed.ignoredFeatures)

        // 2. Malformed slider (min > max, NaN default) never throws
        val badSliderManifest =
            """
            {
              "id": "bad-slider",
              "name": "Bad Slider",
              "settings": [
                { "key": "s1", "type": "slider", "min": 200, "default": "NaN", "step": 0.1 },
                { "key": "s2", "type": "slider", "min": 50, "max": 10, "default": "30" }
              ],
              "player": {
                "blocks": [
                  { "type": "shape", "shape": "circle", "width": 16, "color": "#FFFFFF" },
                  { "type": "shader", "shader": "shaders/bar.agsl", "uniforms": { "glow": "${'$'}glow|#39C5BB", "accent": "accent" } }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("bad-slider", badSliderManifest)!!
        val s1 = doc.settings[0]
        val s2 = doc.settings[1]
        assertTrue(s1.maxValue!! > s1.minValue!!)
        assertTrue(s2.maxValue!! > s2.minValue!!)
        assertEquals("0", formatSliderSettingValue(Float.NaN, 0.1f))
        assertEquals(200f, snapSliderSettingValue(Float.NaN, 200f, 100f, 0.1f), 0.001f)

        // 3. Circle shape with width-only gets height == width (16dp, not 2dp)
        val circle = doc.players.single().blocks[0] as MochyBlock.ShapeBlock
        assertEquals(16f, circle.common.height!!, 0.001f)

        // 4. ShaderBlock extracts dynamic colorUniformTokens
        val shader = doc.players.single().blocks[1] as MochyBlock.ShaderBlock
        assertEquals("\$glow|#39C5BB", shader.colorUniformTokens["glow"])
        assertEquals("accent", shader.colorUniformTokens["accent"])

        // 5. MochySkinSettingsStore preserves untouched disk keys when setSetting runs before hydration
        val store = MochySkinSettingsStore.inMemoryForTest()
        store.setSetting("mod1", "keyA", "newA")
        store.hydrateFromJsonForTest("""{"mod1":{"keyA":"oldA","keyB":"savedB"}}""")
        val merged = store.settingsFor("mod1")
        assertEquals("newA", merged["keyA"])
        assertEquals("savedB", merged["keyB"])
    }

    @Test
    fun `second hostile audit fixes reject NaN floats, clamp extreme sliders, protect clearModule hydration, live clock, and AGSL guards`() {
        // 1. JSON string "NaN" / "Infinity" must never propagate into parsed float fields or menuStyle.glass
        val nanManifest =
            """
            {
              "id": "nan-test",
              "name": "NaN Test",
              "settings": [
                { "key": "huge", "label": "Huge", "type": "slider", "min": -3.4e38, "max": 3.4e38, "default": 0 },
                { "key": "ulp", "label": "ULP", "type": "slider", "min": 16777216, "max": 16777216, "default": 16777216 }
              ],
              "player": {
                "padding": "NaN",
                "gap": "Infinity",
                "menuStyle": { "glass": "NaN" },
                "blocks": [
                  { "type": "cover", "width": 0, "height": 0, "corner": "NaN" },
                  { "type": "lyrics", "style": "custom", "sweep": true }
                ]
              }
            }
            """.trimIndent()
        val doc = MochySkinDslParser.parseJson("nan-test", nanManifest)!!
        val player = doc.players.single()
        assertTrue(player.padding.isFinite())
        assertTrue(player.gap.isFinite())
        assertTrue(player.menuStyle!!.glass.isFinite())
        val cover = player.blocks[0] as MochyBlock.CoverBlock
        assertTrue(cover.corner.isFinite())

        // 2. Extreme slider bounds are clamped so (max - min).isFinite() and hi > lo
        val hugeSlider = doc.settings.first { it.key == "huge" }
        assertTrue((hugeSlider.maxValue!! - hugeSlider.minValue!!).isFinite())
        assertTrue(hugeSlider.maxValue!! > hugeSlider.minValue!!)
        val ulpSlider = doc.settings.first { it.key == "ulp" }
        assertTrue(ulpSlider.maxValue!! > ulpSlider.minValue!!)

        // 3. doesVisibleTreeNeedLiveClock enables 120 Hz clock for LyricsBlock(sweep=true) and on.beat triggers
        val lyricsCtx = MochyConditionContext(hasLyrics = true)
        assertTrue(
            app.vibra.ui.player.mochy.doesVisibleTreeNeedLiveClock(
                blocks = listOf(player.blocks[1]),
                ctx = lyricsCtx,
                isPlaying = true,
                isScrubbing = false,
            ),
        )
        val beatBlock =
            MochyBlock.SpaceBlock(
                common =
                    MochyBlockCommon(
                        onTriggers =
                            listOf(
                                MochyOnTriggerSpec(
                                    event = "beat",
                                    keyframesName = "kick",
                                    durationMs = 200,
                                ),
                            ),
                    ),
            )
        assertTrue(
            app.vibra.ui.player.mochy.doesVisibleTreeNeedLiveClock(
                blocks = listOf(beatBlock),
                ctx = MochyConditionContext(),
                isPlaying = true,
                isScrubbing = false,
            ),
        )

        // 4. clearModule followed by setSetting before hydration must NOT resurrect old disk keys
        val store = MochySkinSettingsStore.inMemoryForTest()
        store.clearModule("modA")
        store.setSetting("modA", "k1", "fresh")
        store.hydrateFromJsonForTest("""{"modA":{"k1":"old","k2":"stale"}}""")
        val modA = store.settingsFor("modA")
        assertEquals("fresh", modA["k1"])
        assertNull("Cleared key k2 must not be resurrected on hydration", modA["k2"])

        // 5. AGSL forward declaration of main(...) must not break wrapStraightAlphaGuard
        val forwardDeclShader =
            """
            half4 main(float2 p);
            half4 main(float2 p) {
                return half4(1.0, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        val wrapped = MochyAgslValidator.validate(forwardDeclShader) as MochyAgslValidator.ValidationResult.Valid
        assertTrue(wrapped.sanitizedSource.contains("half4 _vibra_user_main(float2 p) {"))
        assertEquals(
            "Only the wrapper main(float2 _vp) definition should remain",
            1,
            Regex("""\bhalf4\s+main\s*\([^)]*\)\s*\{""").findAll(wrapped.sanitizedSource).count(),
        )

        // 6. AGSL mutatesInductionVar rejects bitwise compound ops and parenthesized lvalues
        val bitwiseLoop =
            """
            half4 main(float2 p) {
                float a = 0.0;
                for (int i = 0; i < 4; i++) {
                    i &= 0;
                    a += 0.1;
                }
                return half4(a, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(bitwiseLoop) is MochyAgslValidator.ValidationResult.Rejected)

        val parenLoop =
            """
            half4 main(float2 p) {
                float a = 0.0;
                for (int i = 0; i < 4; i++) {
                    (i)--;
                    a += 0.1;
                }
                return half4(a, 0.0, 0.0, 1.0);
            }
            """.trimIndent()
        assertTrue(MochyAgslValidator.validate(parenLoop) is MochyAgslValidator.ValidationResult.Rejected)
    }

    private fun collectUnknownBlockTypes(root: kotlinx.serialization.json.JsonObject): Set<String> {
        val known =
            setOf(
                "stack", "column", "row", "box", "group", "panel", "card", "scroll", "scroller",
                "space", "cover", "artwork", "text", "title", "artist", "album", "time", "blur",
                "progress", "seek", "seekbar", "slider", "volume", "shape", "path", "vector", "svg",
                "image", "shader", "button", "lyrics", "queue", "upnext", "visualizer", "bottombar", "deck",
                "play", "playpause", "controls", "transport",
            )
        val unknown = linkedSetOf<String>()

        fun walkArr(elem: kotlinx.serialization.json.JsonElement?) {
            when (elem) {
                is kotlinx.serialization.json.JsonArray -> elem.forEach(::walkArr)
                is kotlinx.serialization.json.JsonObject -> {
                    val t = (elem["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.lowercase()
                    if (!t.isNullOrEmpty() && t !in known) unknown += t
                    walkArr(elem["blocks"])
                }
                else -> Unit
            }
        }

        fun walkPlayer(pObj: kotlinx.serialization.json.JsonObject?) {
            if (pObj == null) return
            walkArr(pObj["header"])
            walkArr(pObj["blocks"])
            (pObj["lyricsPage"] as? kotlinx.serialization.json.JsonObject)?.let { sp ->
                walkArr(sp["header"])
                walkArr(sp["blocks"])
            }
            (pObj["queuePage"] as? kotlinx.serialization.json.JsonObject)?.let { sp ->
                walkArr(sp["header"])
                walkArr(sp["blocks"])
            }
            (pObj["variants"] as? kotlinx.serialization.json.JsonArray)?.forEach { v ->
                walkPlayer(v as? kotlinx.serialization.json.JsonObject)
            }
        }

        walkPlayer(root["player"] as? kotlinx.serialization.json.JsonObject)
        (root["players"] as? kotlinx.serialization.json.JsonArray)?.forEach { p ->
            walkPlayer(p as? kotlinx.serialization.json.JsonObject)
        }
        return unknown
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
