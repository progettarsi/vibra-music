/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Architectural guardrail enforcing VIBRA's non-negotiable blur & glass performance rules
 * (DESIGN.md §7). Fails fast in unit tests if any future update reintroduces GPU/RenderThread
 * regressions on 120 Hz devices.
 */
class VibraBlurArchitectureGuardTest {
    private fun vibraUiDir(): File {
        val candidates =
            listOf(
                File("src/main/kotlin/app/vibra/ui"),
                File("app/src/main/kotlin/app/vibra/ui"),
            )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/vibra/ui from workingDir=${File(".").absolutePath}")
    }

    private fun uiKotlinFiles(): List<File> =
        vibraUiDir()
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList()

    private fun stripComments(source: String): String {
        val noBlock = source.replace(Regex("/\\*.*?\\*/", setOf(RegexOption.DOT_MATCHES_ALL)), "")
        return noBlock
            .lines()
            .joinToString("\n") { line ->
                val idx = line.indexOf("//")
                if (idx >= 0) line.substring(0, idx) else line
            }
    }

    @Test
    fun `never use Balanced or Quality HazePerformanceMode in Vibra UI`() {
        val violations = mutableListOf<String>()
        for (file in uiKotlinFiles()) {
            val code = stripComments(file.readText())
            if (code.contains("HazePerformanceMode.Balanced") || code.contains("HazePerformanceMode.Quality")) {
                violations += file.relativeTo(vibraUiDir()).path
            }
        }
        assertTrue(
            "Forbidden HazePerformanceMode.Balanced/Quality found in $violations. " +
                "Always use HazePerformanceMode.Performance (0.5x linear = 25% pixels, lossless for >= 14 dp blur).",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never use HazeProgressive AGSL 72-tap shader in Vibra UI`() {
        val violations = mutableListOf<String>()
        for (file in uiKotlinFiles()) {
            val code = stripComments(file.readText())
            if (code.contains("HazeProgressive") || code.contains("progressive(")) {
                violations += file.relativeTo(vibraUiDir()).path
            }
        }
        assertTrue(
            "Forbidden HazeProgressive found in $violations. " +
                "HazeProgressive executes 2 custom AGSL RuntimeShaders (~72 taps/pixel) on Android 13+. " +
                "Use native hardware blur + HazeBlurStyle { mask(...) } + backgroundColor(...) instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never nest backdropHaze or local rememberHazeState in Vibra screen scaffolds`() {
        val screenFiles =
            setOf(
                "home/VibraHomeScreen.kt",
                "profile/VibraProfileScreen.kt",
                "library/VibraLibrary.kt",
                "detail/VibraMediaDetailScaffold.kt",
                "detail/VibraArtistDetail.kt",
                "detail/VibraArtistSubScreenScaffold.kt",
            )
        val violations = mutableListOf<String>()
        for (rel in screenFiles) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected screen file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            if (code.contains("backdropHaze") || code.contains("rememberHazeState(")) {
                violations += rel
            }
            if (!code.contains("rememberScreenHazeSource()")) {
                violations += "$rel (missing rememberScreenHazeSource())"
            }
        }
        assertTrue(
            "Screen HazeSource nesting violation in $violations. " +
                "Screens must share appHazeState via rememberScreenHazeSource() (1 full-screen HazeSource total) " +
                "and never create a separate backdropHaze or local rememberHazeState().",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never apply per-row live Haze blur inside VibraDetailTrackRow or vibraGroupedGlassItem`() {
        val rowsFile = File(vibraUiDir(), "detail/VibraMediaDetailRows.kt")
        assertTrue("Expected file missing: detail/VibraMediaDetailRows.kt", rowsFile.isFile)
        val rowsCode = stripComments(rowsFile.readText())
        val trackRowStart = rowsCode.indexOf("fun VibraDetailTrackRow(")
        val footerStart = rowsCode.indexOf("fun VibraMediaDetailFooter(")
        assertTrue("Expected VibraDetailTrackRow in VibraMediaDetailRows.kt", trackRowStart >= 0 && footerStart > trackRowStart)
        val trackRowBody = rowsCode.substring(trackRowStart, footerStart)
        assertTrue(
            "Forbidden per-row live Haze blur inside VibraDetailTrackRow. " +
                "Virtualized lists must use the single-pass O(1) VibraVirtualizedGlassGroupBackdrop instead of per-row blur.",
            !trackRowBody.contains("vibraGlassSurface(") && !trackRowBody.contains("hazeBlur("),
        )

        val glassFile = File(vibraUiDir(), "components/VibraGlass.kt")
        val glassCode = stripComments(glassFile.readText())
        val groupedStart = glassCode.indexOf("fun Modifier.vibraGroupedGlassItem(")
        val glassItemsStart = glassCode.indexOf("inline fun <T> LazyListScope.vibraGlassItems(")
        assertTrue("Expected vibraGroupedGlassItem in VibraGlass.kt", groupedStart >= 0 && glassItemsStart > groupedStart)
        val groupedBody = glassCode.substring(groupedStart, glassItemsStart)
        assertTrue(
            "Forbidden per-row live Haze blur inside vibraGroupedGlassItem. " +
                "Use VibraVirtualizedGlassGroupBackdrop for O(1) continuous blur across virtualized rows.",
            !groupedBody.contains("vibraGlassSurface(") && !groupedBody.contains("hazeBlur("),
        )
    }

    @Test
    fun `exiting PageFrame isolates its HazeState from the revealed origin screen`() {
        val pageMotionFile = File(vibraUiDir(), "shell/PageMotion.kt")
        assertTrue("Expected file missing: shell/PageMotion.kt", pageMotionFile.isFile)
        val code = stripComments(pageMotionFile.readText())
        assertTrue(
            "PageFrame must isolate PostExit pages onto an exiting HazeState with LocalScreenHazeSourceRegistry provides null " +
                "so closing buttons never sample the revealed origin screen.",
            code.contains("EnterExitState.PostExit") &&
                code.contains("LocalVibraHazeState provides") &&
                code.contains("LocalScreenHazeSourceRegistry provides null"),
        )
    }

    @Test
    fun `foreground chrome surfaces must use unified vibraGlassSurface and stacked blur context`() {
        val requiredSurfaceFiles =
            setOf(
                "dock/VibraDock.kt",
                "player/PlayerComponents.kt",
                "lyrics/LyricsExportDialog.kt",
                "components/VibraConfirmDialog.kt",
                "components/VibraPopups.kt",
                "components/VibraAlertDialog.kt",
            )
        val missingSurface = mutableListOf<String>()
        for (rel in requiredSurfaceFiles) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            if (!code.contains("vibraGlassSurface(")) {
                missingSurface += rel
            }
        }
        assertTrue(
            "Foreground chrome surfaces missing unified vibraGlassSurface() in $missingSurface (DESIGN.md §7).",
            missingSurface.isEmpty(),
        )

        val requiredStackHosts =
            setOf(
                "components/VibraModalHost.kt",
                "components/VibraTopBar.kt",
                "shell/VibraAppShell.kt",
                "search/VibraSearchLayer.kt",
                "home/VibraHomeScreen.kt",
                "library/VibraLibrary.kt",
                "profile/VibraProfileScreen.kt",
                "detail/VibraArtistDetail.kt",
                "detail/VibraArtistSubScreenScaffold.kt",
                "detail/VibraMediaDetailScaffold.kt",
                "player/VibraPlayer.kt",
                "player/VibraQueue.kt",
            )
        val missingStack = mutableListOf<String>()
        for (rel in requiredStackHosts) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            if (!code.contains("ProvideVibraBlurStack(") && !code.contains("LocalVibraBlurStack provides")) {
                missingStack += rel
            }
        }
        assertTrue(
            "Overlapping blur hosts missing stacked blur propagation in $missingStack (DESIGN.md §7).",
            missingStack.isEmpty(),
        )
    }

    @Test
    fun `VibraSearchLayer shares a single hoisted searchFeedHaze without per-tab rememberHazeState`() {
        val file = File(vibraUiDir(), "search/VibraSearchLayer.kt")
        assertTrue("Expected file missing: search/VibraSearchLayer.kt", file.isFile)
        val code = stripComments(file.readText())
        val count = Regex("""rememberHazeState\s*\(""").findAll(code).count()
        assertTrue(
            "VibraSearchLayer should only have the optional default parameter rememberHazeState() (found $count), " +
                "sharing one hoisted searchFeedHaze from VibraAppShell across all tabs and Dock.",
            count <= 1,
        )
    }

    @Test
    fun `never use full-screen live Modifier blur on detail screen backdrops`() {
        val backdropFiles =
            setOf(
                "detail/VibraArtistDetail.kt",
                "detail/VibraArtistSubScreenScaffold.kt",
                "detail/VibraMediaDetailBackdrop.kt",
                "components/VibraHomeHeaderGrid.kt",
            )
        val violations = mutableListOf<String>()
        for (rel in backdropFiles) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            if (Regex("""\.blur\s*\(""").containsMatchIn(code)) {
                violations += rel
            }
        }
        assertTrue(
            "Forbidden live Modifier.blur() found in static/scrolling backdrop $violations. " +
                "Pre-blur once into a cached downscaled bitmap (VibraBlurredHeader) instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never allocate uncached RenderEffect createBlurEffect outside approved LRU caches`() {
        val allowedCaches =
            setOf(
                "detail/VibraBlurReveal.kt",
                "player/VibraPlayer.kt",
                "motion/LiquidGoo.kt",
            )
        val violations = mutableListOf<String>()
        for (file in uiKotlinFiles()) {
            val rel = file.relativeTo(vibraUiDir()).path.replace('\\', '/')
            if (rel in allowedCaches) continue
            val code = stripComments(file.readText())
            if (code.contains("RenderEffect.createBlurEffect(")) {
                violations += rel
            }
        }
        assertTrue(
            "Uncached RenderEffect.createBlurEffect() found in $violations. " +
                "Reuse cachedDetailBlurEffect() or timerBlurEffect() to avoid per-frame RenderEffect allocations.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never use Offscreen DstIn wrappers around VibraEdgeFade or VibraHomeHeaderGrid`() {
        val forbiddenOffscreenFiles =
            setOf(
                "components/VibraGlass.kt",
                "components/VibraHomeHeaderGrid.kt",
            )
        val violations = mutableListOf<String>()
        for (rel in forbiddenOffscreenFiles) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            if (code.contains("CompositingStrategy.Offscreen")) {
                violations += rel
            }
        }
        assertTrue(
            "Forbidden CompositingStrategy.Offscreen found in $violations. " +
                "Use HazeBlurStyle { mask(...) } for edge fades and bake dissolve alpha into pre-composited bitmaps.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never use live clipOutPath in vibraOuterShadow`() {
        val file = File(vibraUiDir(), "components/VibraGlass.kt")
        val code = stripComments(file.readText())
        if (code.contains("clipOutPath(")) {
            fail(
                "Forbidden live clipOutPath() found in VibraGlass.kt. " +
                    "vibraOuterShadow must bake its interior cutout into the cached half-res bitmap texture.",
            )
        }
    }

    @Test
    fun `full-screen overlays and edge fades must specify opaque backgroundColor in HazeBlurStyle`() {
        val files =
            setOf(
                "shell/VibraAppShell.kt",
                "components/VibraModalHost.kt",
                "components/VibraGlass.kt",
                "search/VibraSearchLayer.kt",
            )
        val styleBlockRegex = Regex("""HazeBlurStyle\s*\{([^}]*)\}""", setOf(RegexOption.DOT_MATCHES_ALL))
        val violations = mutableListOf<String>()
        for (rel in files) {
            val file = File(vibraUiDir(), rel)
            val code = stripComments(file.readText())
            for (match in styleBlockRegex.findAll(code)) {
                val body = match.groupValues[1]
                if (!body.contains("backgroundColor(")) {
                    violations += rel
                }
            }
        }
        assertTrue(
            "HazeBlurStyle without backgroundColor(...) found in $violations. " +
                "Always set backgroundColor(...) so sharp underlying text never bleeds through transparent source pixels.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `HomeBlockPagerDeck keeps beyondViewportPageCount at zero`() {
        val file = File(vibraUiDir(), "home/VibraHomeComponents.kt")
        val code = stripComments(file.readText())
        val match = Regex("""beyondViewportPageCount\s*=\s*(\d+)""").find(code)
        val value = match?.groupValues?.get(1)?.toIntOrNull()
        assertTrue(
            "HomeBlockPagerDeck must keep beyondViewportPageCount = 0 (found: $value) to prevent composing off-screen cover grids during vertical scroll.",
            value == null || value == 0,
        )
    }

    @Test
    fun `PageFrame keeps content in a single CompositionLocalProvider slot group`() {
        val pageMotionFile = File(vibraUiDir(), "shell/PageMotion.kt")
        val code = stripComments(pageMotionFile.readText())
        val frameStart = code.indexOf("internal fun AnimatedVisibilityScope.PageFrame(")
        val frameEnd = code.indexOf("internal class FrameGeometry")
        assertTrue("Expected PageFrame bounds in PageMotion.kt", frameStart >= 0 && frameEnd > frameStart)
        val frameBody = code.substring(frameStart, frameEnd)
        val providerCalls = Regex("""CompositionLocalProvider\s*\(""").findAll(frameBody).count()
        assertTrue(
            "PageFrame must call CompositionLocalProvider exactly once (found: $providerCalls). " +
                "Branching content across two CompositionLocalProvider calls disposes and recreates pages on PostExit, " +
                "breaking rememberSaveable return origins and flickering page backgrounds/titles.",
            providerCalls == 1,
        )
    }

    @Test
    fun `LocalPlaylistScreen emits vibraGlassItems for virtualized tracklist`() {
        val candidates =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/ui/screens/playlist/LocalPlaylistScreen.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/playlist/LocalPlaylistScreen.kt"),
            )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate LocalPlaylistScreen.kt")
        val code = stripComments(file.readText())
        assertTrue(
            "LocalPlaylistScreen must use vibraGlassItems(...) for virtualized rows so VibraVirtualizedGlassGroupBackdrop draws the glass surface.",
            code.contains("vibraGlassItems("),
        )
    }

    @Test
    fun `VibraAppShell fallback hazeSource stays above screen Layer 1 zIndex`() {
        val shellFile = File(vibraUiDir(), "shell/VibraAppShell.kt")
        assertTrue("Expected file missing: shell/VibraAppShell.kt", shellFile.isFile)
        val code = stripComments(shellFile.readText())
        val match =
            Regex("""val\s+shellHazeMod\s*=.*?hazeSource\s*\([^)]*zIndex\s*=\s*([0-9.]+)f""", setOf(RegexOption.DOT_MATCHES_ALL))
                .find(code)
        val zIndex = match?.groupValues?.get(1)?.toFloatOrNull()
        assertTrue(
            "VibraAppShell fallback shellHazeMod must use zIndex > 1f (found: $zIndex) so inner screen Layer 1 " +
                "(zIndex = 1f) HazeSourceSelection.Behind effects can never select this ancestor source on transition frames.",
            zIndex != null && zIndex > 1f && zIndex < 2f,
        )
    }
}
