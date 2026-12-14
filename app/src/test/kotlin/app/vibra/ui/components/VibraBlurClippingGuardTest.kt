/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.ui.unit.dp
import app.vibra.ui.detail.blurBleedFor
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Step 4 anti-regression guardrail ensuring:
 * 1. No UI file calls `Modifier.blur(...)` without specifying an explicit [BlurredEdgeTreatment].
 * 2. Floating reveal & transition blur primitives (`VibraBlurReveal`, `VibraAutoDjBlurCrossfade`,
 *    `vibraBlurRevealOnChange`, `BlurFadeTransition`, `LiveLyricsPreviewSlot`, floating Player chrome)
 *    strictly use `TileMode.DECAL` + `clip = false` + unbounded bleed layers and reset `renderEffect = null`
 *    at rest (never `TileMode.CLAMP`, which stays reserved for full-bleed backdrops/covers).
 * 3. Queue (`VibraQueue.kt`) and Lyrics (`LyricsEnhanced.kt` / `LyricsScreen.kt`) share the unified
 *    v2 `VibraSharedBlurLayer` + `VibraEdgeFade` top/bottom scroll blur standard, and Lyrics share
 *    selection mode overlays `LyricsSelectionBar` at the bottom without resizing the lyrics viewport.
 */
class VibraBlurClippingGuardTest {
    private fun mainKotlinRoot(): File {
        val candidates =
            listOf(
                File("src/main/kotlin"),
                File("app/src/main/kotlin"),
            )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/kotlin from workingDir=${File(".").absolutePath}")
    }

    private fun uiKotlinFiles(): List<File> {
        val root = mainKotlinRoot()
        val dirs =
            listOf(
                File(root, "app/vibra/ui"),
                File(root, "moe/rukamori/archivetune/ui"),
            ).filter { it.isDirectory }
        return dirs
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
            .sortedBy { it.path }
    }

    private fun stripComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("\"\"\"")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append("\"\"\"")
                            i += 3
                            break
                        }
                        out.append(source[i++])
                    }
                }
                c == '"' -> {
                    out.append(c)
                    i++
                    while (i < n) {
                        val sc = source[i++]
                        out.append(sc)
                        if (sc == '\\' && i < n) {
                            out.append(source[i++])
                        } else if (sc == '"') {
                            break
                        }
                    }
                }
                c == '\'' -> {
                    out.append(c)
                    i++
                    while (i < n) {
                        val sc = source[i++]
                        out.append(sc)
                        if (sc == '\\' && i < n) {
                            out.append(source[i++])
                        } else if (sc == '\'') {
                            break
                        }
                    }
                }
                c == '/' && next == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') i++
                }
                c == '/' && next == '*' -> {
                    i += 2
                    var depth = 1
                    while (i < n && depth > 0) {
                        if (source[i] == '/' && i + 1 < n && source[i + 1] == '*') {
                            depth++
                            i += 2
                        } else if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                            depth--
                            i += 2
                        } else {
                            if (source[i] == '\n') out.append('\n')
                            i++
                        }
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun extractCallArgs(code: String, openParenIndex: Int): String {
        var depth = 0
        var i = openParenIndex
        val n = code.length
        while (i < n) {
            when (code[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return code.substring(openParenIndex + 1, i)
                }
            }
            i++
        }
        return code.substring(openParenIndex + 1)
    }

    @Test
    fun `every Modifier blur call across UI specifies BlurredEdgeTreatment explicitly`() {
        val root = mainKotlinRoot()
        val blurCallRegex = Regex("""\.blur\s*\(""")
        val violations = mutableListOf<String>()

        for (file in uiKotlinFiles()) {
            val code = stripComments(file.readText())
            for (match in blurCallRegex.findAll(code)) {
                val openParen = match.range.last
                val args = extractCallArgs(code, openParen)
                if (!args.contains("BlurredEdgeTreatment")) {
                    val rel = file.relativeTo(root).path.replace('\\', '/')
                    violations += "$rel (args: ${args.trim().replace('\n', ' ')})"
                }
            }
        }

        assertTrue(
            "Modifier.blur(...) without explicit BlurredEdgeTreatment found in $violations. " +
                "Always pass BlurredEdgeTreatment.Unbounded for floating elements or BlurredEdgeTreatment.Rectangle explicitly for full-bleed backgrounds.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `floating reveal primitives use TileMode DECAL, unbounded bleed layer, and clear renderEffect at rest`() {
        val root = mainKotlinRoot()
        val revealFile = File(root, "app/vibra/ui/detail/VibraBlurReveal.kt")
        assertTrue("Expected VibraBlurReveal.kt", revealFile.isFile)
        val revealCode = stripComments(revealFile.readText())

        val detailFnStart = revealCode.indexOf("fun cachedDetailBlurEffect(")
        val clampedFnStart = revealCode.indexOf("fun cachedClampedBlurEffect(")
        assertTrue(
            "VibraBlurReveal.kt must separate cachedDetailBlurEffect (DECAL) and cachedClampedBlurEffect (CLAMP).",
            detailFnStart >= 0 && clampedFnStart > detailFnStart,
        )
        val detailFnBody = revealCode.substring(detailFnStart, clampedFnStart)
        assertTrue(
            "cachedDetailBlurEffect must use FrameworkShader.TileMode.DECAL for floating elements/reveals.",
            detailFnBody.contains("TileMode.DECAL"),
        )
        assertFalse(
            "cachedDetailBlurEffect must never use TileMode.CLAMP (which causes rectangular cutoff boxes on floating elements).",
            detailFnBody.contains("TileMode.CLAMP"),
        )

        val clampedFnEnd = revealCode.indexOf("fun blurBleedFor(")
        assertTrue("Expected blurBleedFor helper in VibraBlurReveal.kt", clampedFnEnd > clampedFnStart)
        val clampedFnBody = revealCode.substring(clampedFnStart, clampedFnEnd)
        assertTrue(
            "cachedClampedBlurEffect must use FrameworkShader.TileMode.CLAMP strictly for full-bleed backdrops/covers.",
            clampedFnBody.contains("TileMode.CLAMP"),
        )

        assertTrue(
            "VibraBlurReveal.kt must provide vibraUnboundedBlurLayer with explicit clip = false.",
            revealCode.contains("fun Modifier.vibraUnboundedBlurLayer(") &&
                revealCode.contains("clip = false"),
        )

        val onChangeStart = revealCode.indexOf("fun Modifier.vibraBlurRevealOnChange(")
        assertTrue("Expected vibraBlurRevealOnChange in VibraBlurReveal.kt", onChangeStart >= 0)
        val onChangeBody = revealCode.substring(onChangeStart)
        assertTrue(
            "vibraBlurRevealOnChange must explicitly clear renderEffect = null at rest and keep clip = false.",
            onChangeBody.contains("clip = false") && onChangeBody.contains("renderEffect = null"),
        )

        val crossfadeStart = revealCode.indexOf("fun <T> VibraAutoDjBlurCrossfade(")
        assertTrue("Expected VibraAutoDjBlurCrossfade in VibraBlurReveal.kt", crossfadeStart >= 0)
        val crossfadeBody = revealCode.substring(crossfadeStart, onChangeStart)
        assertTrue(
            "VibraAutoDjBlurCrossfade must use vibraUnboundedBlurLayer so Stat cards/rows never hit rectangular blur barriers.",
            crossfadeBody.contains("vibraUnboundedBlurLayer(") && crossfadeBody.contains("renderEffect ="),
        )
    }

    @Test
    fun `player floating chrome and live lyrics preview avoid clamped or clipped reveal blur`() {
        val root = mainKotlinRoot()
        val playerFile = File(root, "app/vibra/ui/player/VibraPlayer.kt")
        assertTrue("Expected VibraPlayer.kt", playerFile.isFile)
        val playerCode = stripComments(playerFile.readText())
        assertTrue(
            "VibraPlayer.kt must provide timerUnboundedBlurEffect (TileMode.DECAL) and apply vibraUnboundedBlurLayer to floating chrome.",
            playerCode.contains("internal fun timerUnboundedBlurEffect(") &&
                playerCode.contains("TileMode.DECAL") &&
                playerCode.contains("vibraUnboundedBlurLayer("),
        )

        val componentsFile = File(root, "app/vibra/ui/player/PlayerComponents.kt")
        assertTrue("Expected PlayerComponents.kt", componentsFile.isFile)
        val componentsCode = stripComments(componentsFile.readText())
        val slotStart = componentsCode.indexOf("internal fun LiveLyricsPreviewSlot(")
        val dotsStart = componentsCode.indexOf("private fun LyricsLoadingDots(")
        assertTrue("Expected LiveLyricsPreviewSlot in PlayerComponents.kt", slotStart >= 0 && dotsStart > slotStart)
        val slotBody = componentsCode.substring(slotStart, dotsStart)
        assertTrue(
            "LiveLyricsPreviewSlot must use vibraUnboundedBlurLayer, rememberRealBlurEnabled(), and SizeTransform(clip = false).",
            slotBody.contains("vibraUnboundedBlurLayer(") &&
                slotBody.contains("rememberRealBlurEnabled()") &&
                slotBody.contains("SizeTransform(clip = false)"),
        )
    }

    @Test
    fun `Queue and Lyrics unify top and bottom scroll blur via VibraEdgeFade and Lyrics share bar overlays without layout jump`() {
        val root = mainKotlinRoot()

        val gradFile = File(root, "app/vibra/ui/components/VibraGraduatedEdgeBlur.kt")
        assertTrue("Expected VibraGraduatedEdgeBlur.kt", gradFile.isFile)
        val gradCode = stripComments(gradFile.readText())
        assertTrue(
            "VibraGraduatedEdgeBlur must support fadeOuterEdge (uFadeOutStart) so floating overlay blur edges dissolve cleanly above SeekBar.",
            gradCode.contains("fadeOuterEdge: Boolean") && gradCode.contains("uFadeOutStart"),
        )

        val queueFile = File(root, "app/vibra/ui/player/VibraQueue.kt")
        assertTrue("Expected VibraQueue.kt", queueFile.isFile)
        val queueCode = stripComments(queueFile.readText())
        assertTrue(
            "VibraQueue.kt must reuse unified VibraEdgeFade for both Top and Bottom with enableBlur = true and fadeOuterEdge = true.",
            queueCode.contains("VibraEdgeFade(") &&
                queueCode.contains("edge = EdgePosition.Top") &&
                queueCode.contains("edge = EdgePosition.Bottom") &&
                queueCode.contains("enableBlur = true") &&
                queueCode.contains("fadeOuterEdge = true"),
        )
        assertFalse(
            "VibraQueue.kt must not duplicate ad-hoc vibraSharedMaskedEdgeSample or hazeBlur edge strips.",
            queueCode.contains("vibraSharedMaskedEdgeSample(") || queueCode.contains("hazeBlur("),
        )

        val lyricsFile = File(root, "moe/rukamori/archivetune/ui/component/LyricsEnhanced.kt")
        assertTrue("Expected LyricsEnhanced.kt", lyricsFile.isFile)
        val lyricsCode = stripComments(lyricsFile.readText())
        assertTrue(
            "LyricsEnhanced.kt must wire VibraSharedBlurLayer + unified VibraEdgeFade (Top & Bottom) + ProvideVibraBlurStack.",
            lyricsCode.contains("rememberVibraSharedBlurLayer(") &&
                lyricsCode.contains("vibraSharedBlurSource(") &&
                lyricsCode.contains("VibraEdgeFade(") &&
                lyricsCode.contains("edge = EdgePosition.Top") &&
                lyricsCode.contains("edge = EdgePosition.Bottom") &&
                lyricsCode.contains("ProvideVibraBlurStack("),
        )
        assertTrue(
            "LyricsEnhanced.kt must overlay LyricsSelectionBar inside AnimatedVisibility at Alignment.BottomCenter (never resizing a Column).",
            lyricsCode.contains("AnimatedVisibility(") &&
                lyricsCode.contains("Alignment.BottomCenter") &&
                lyricsCode.contains("LyricsSelectionBar("),
        )
        assertFalse(
            "LyricsEnhanced.kt must not wrap the lyrics viewport in a Column with Modifier.weight(1f) that shifts when entering share mode.",
            lyricsCode.contains("Column(modifier.fillMaxSize())"),
        )
    }

    @Test
    fun `blurBleedFor scales safely and caps at 28 dp for 120 Hz GPU efficiency`() {
        assertEquals(0.dp, blurBleedFor(0.dp))
        assertEquals(15.dp, blurBleedFor(6.dp))
        assertEquals(25.dp, blurBleedFor(10.dp))
        assertEquals(28.dp, blurBleedFor(12.dp))
        assertEquals(28.dp, blurBleedFor(24.dp))
    }
}
