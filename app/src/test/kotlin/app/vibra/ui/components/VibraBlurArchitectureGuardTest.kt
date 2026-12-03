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
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                // Triple-quoted string literal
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
                // Double-quoted string literal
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
                // Single-quoted char literal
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
                // Line comment
                c == '/' && next == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') i++
                }
                // Block comment (supports nested /* ... */ in Kotlin)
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
                "settings/VibraSettingsComponents.kt",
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
                "settings/VibraAboutSettingsScreen.kt",
                "settings/VibraAboutWaveShader.kt",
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
                "components/VibraSharedBlur.kt",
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

    @Test
    fun `VibraDock MiniPlayerProgressBar uses pure GPU shader instead of per-frame BlurMaskFilter`() {
        val dockFile = File(vibraUiDir(), "dock/VibraDock.kt")
        assertTrue("Expected file missing: dock/VibraDock.kt", dockFile.isFile)
        val code = stripComments(dockFile.readText())
        assertTrue(
            "Forbidden BlurMaskFilter found in VibraDock.kt. Use pure GPU ComposeShader gradients for 0-FBO 120 Hz progress glow.",
            !code.contains("BlurMaskFilter"),
        )
    }

    @Test
    fun `PageFrame freezes exiting pages and covered pages to prevent transition FBO thrashing`() {
        val pageMotionFile = File(vibraUiDir(), "shell/PageMotion.kt")
        val code = stripComments(pageMotionFile.readText())
        assertTrue(
            "PageFrame must freeze exiting top pages via vibraFrozenSnapshot and pause covered pages via LocalSharedBlurFrozen.",
            code.contains("vibraFrozenSnapshot(") && code.contains("LocalSharedBlurFrozen provides"),
        )
    }

    @Test
    fun `screens wire single-pass VibraSharedBlurLayer instead of per-card Haze blur`() {
        val requiredSharedBlurHosts =
            setOf(
                "home/VibraHomeScreen.kt",
                "library/VibraLibrary.kt",
                "profile/VibraProfileScreen.kt",
                "detail/VibraArtistDetail.kt",
                "detail/VibraArtistSubScreenScaffold.kt",
                "detail/VibraMediaDetailScaffold.kt",
                "shell/VibraAppShell.kt",
                "search/VibraSearchLayer.kt",
                "player/VibraPlayer.kt",
                "player/VibraQueue.kt",
                "settings/VibraSettingsComponents.kt",
            )
        val missing = mutableListOf<String>()
        for (rel in requiredSharedBlurHosts) {
            val file = File(vibraUiDir(), rel)
            val code = stripComments(file.readText())
            if (!code.contains("vibraSharedBlurSource(")) {
                missing += rel
            }
        }
        assertTrue(
            "Shared single-pass blur engine missing in $missing. Always record once via vibraSharedBlurSource().",
            missing.isEmpty(),
        )
    }

    @Test
    fun `scrolling card and cover shapes use hardware RoundedCornerShape instead of SWPathRenderer paths`() {
        val roundingFile = File(vibraUiDir(), "theme/VibraRounding.kt")
        assertTrue("Expected file missing: theme/VibraRounding.kt", roundingFile.isFile)
        val code = stripComments(roundingFile.readText())
        assertTrue(
            "Scrolling glassCardShape/glassTileShape/glassThumbShape must use hardware RoundedCornerShape (Outline.Rounded -> GPU CircularRRectOp) to avoid thousands of CPU SWPathRenderer texture uploads per scroll.",
            code.contains("val glassCardShape = RoundedCornerShape(") &&
                code.contains("val glassTileShape = RoundedCornerShape(") &&
                code.contains("val glassThumbShape = RoundedCornerShape("),
        )
        val coverFile = File(vibraUiDir(), "components/VibraAlbumCover.kt")
        assertTrue("Expected file missing: components/VibraAlbumCover.kt", coverFile.isFile)
        val coverCode = stripComments(coverFile.readText())
        assertTrue(
            "VibraAlbumCover must not use ContinuousRoundedCornerShape inside scrolling grids.",
            !coverCode.contains("ContinuousRoundedCornerShape("),
        )
    }

    @Test
    fun `Hybrid 1B restricts ContinuousRoundedCornerShape strictly to approved fixed and hero surfaces`() {
        val allowedFiles =
            setOf(
                "components/MenuTokens.kt",
                "components/VibraDialogComponents.kt",
                "player/VibraPlayer.kt",
                "theme/ContinuousRoundedCornerShape.kt",
                "theme/VibraRounding.kt",
            )
        val violations = mutableListOf<String>()
        for (file in uiKotlinFiles()) {
            val rel = file.relativeTo(vibraUiDir()).path.replace('\\', '/')
            if (rel in allowedFiles) continue
            val code = stripComments(file.readText())
            if (code.contains("ContinuousRoundedCornerShape(")) {
                violations += rel
            }
        }
        assertTrue(
            "Forbidden ContinuousRoundedCornerShape instantiation outside approved fixed/hero surfaces in $violations. " +
                "Per Hybrid 1B (DESIGN.md §7-§8), scrolling cards/covers/rows/tiles must use hardware RoundedCornerShape " +
                "(Outline.Rounded -> GPU CircularRRectOp) to avoid thousands of CPU SWPathRenderer texture uploads.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never use BlurMaskFilter outside approved baked LRU shadow cache and LiquidGoo`() {
        val allowedFiles =
            setOf(
                "components/VibraGlass.kt",
                "motion/LiquidGoo.kt",
            )
        val violations = mutableListOf<String>()
        for (file in uiKotlinFiles()) {
            val rel = file.relativeTo(vibraUiDir()).path.replace('\\', '/')
            if (rel in allowedFiles) continue
            val code = stripComments(file.readText())
            if (code.contains("BlurMaskFilter")) {
                violations += rel
            }
        }
        assertTrue(
            "Forbidden BlurMaskFilter found in $violations. " +
                "Never use per-frame BlurMaskFilter on animated widgets; use pure-GPU ComposeShader/Brush + vibraDamageBoundary().",
            violations.isEmpty(),
        )
    }

    @Test
    fun `testTagsAsResourceId must always be gated behind BuildConfig DEBUG`() {
        val violations = mutableListOf<String>()
        for (file in uiKotlinFiles()) {
            val code = stripComments(file.readText())
            if (code.contains("testTagsAsResourceId = true") && !code.contains("BuildConfig.DEBUG")) {
                violations += file.relativeTo(vibraUiDir()).path.replace('\\', '/')
            }
        }
        assertTrue(
            "Un-gated testTagsAsResourceId = true found in $violations. " +
                "Always guard testTagsAsResourceId behind BuildConfig.DEBUG to avoid release semantics traversal overhead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `VibraMarquee animates on GPU layer with static semantics and decorative layers clear semantics`() {
        val marqueeFile = File(vibraUiDir(), "components/VibraMarquee.kt")
        assertTrue("Expected file missing: components/VibraMarquee.kt", marqueeFile.isFile)
        val marqueeCode = stripComments(marqueeFile.readText())
        assertTrue(
            "VibraMarquee must animate via placeWithLayer + clearAndSetSemantics to eliminate 120 FPS layout and semantics bound diffs.",
            marqueeCode.contains("placeWithLayer(") && marqueeCode.contains("clearAndSetSemantics"),
        )

        val glassFile = File(vibraUiDir(), "components/VibraGlass.kt")
        val glassCode = stripComments(glassFile.readText())
        assertTrue(
            "Decorative blur layers in VibraGlass.kt must call clearAndSetSemantics {} so they do not participate in semantics diffing.",
            glassCode.contains("clearAndSetSemantics"),
        )

        val dockFile = File(vibraUiDir(), "dock/VibraDock.kt")
        val dockCode = stripComments(dockFile.readText())
        assertTrue(
            "MiniPlayerProgressBar in VibraDock.kt must isolate high-frequency draws with vibraDamageBoundary() and clearAndSetSemantics {}.",
            dockCode.contains("vibraDamageBoundary()") && dockCode.contains("clearAndSetSemantics"),
        )
    }

    @Test
    fun `VibraSharedBlur isolates redraw loops and App trims shared blur caches on memory pressure`() {
        val sharedBlurFile = File(vibraUiDir(), "components/VibraSharedBlur.kt")
        assertTrue("Expected file missing: components/VibraSharedBlur.kt", sharedBlurFile.isFile)
        val sharedBlurCode = stripComments(sharedBlurFile.readText())
        assertTrue(
            "VibraSharedBlur.kt must isolate vibraSharedBlurSource with graphicsLayer before drawWithContent to prevent parent-child redraw loops.",
            sharedBlurCode.contains("graphicsLayer") && sharedBlurCode.contains("drawWithContent"),
        )

        val appCandidates =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/App.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/App.kt"),
            )
        val appFile = appCandidates.firstOrNull { it.isFile } ?: error("Could not locate App.kt")
        val appCode = stripComments(appFile.readText())
        assertTrue(
            "App.onTrimMemory must invoke trimSharedBlurCaches() to release RenderNode/FBO caches under memory pressure.",
            appCode.contains("trimSharedBlurCaches()"),
        )
    }

    @Test
    fun `MainActivity stabilizes 120 Hz LTPO frame rate and wires modalBackdropBlur`() {
        val mainCandidates =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt"),
            )
        val mainFile = mainCandidates.firstOrNull { it.isFile } ?: error("Could not locate MainActivity.kt")
        val mainCode = stripComments(mainFile.readText())
        assertTrue(
            "MainActivity must stabilize LTPO 120 Hz with preferredFrameRate(FrameRateCategory.High), " +
                "wire modalBackdropBlur via vibraSharedBlurSource, provide LocalVibraBlurTier, and " +
                "release GPU RenderNodes via discardAllSharedBlurLayers() in onStop().",
            mainCode.contains("preferredFrameRate(FrameRateCategory.High)") &&
                mainCode.contains("vibraSharedBlurSource(") &&
                mainCode.contains("LocalVibraBlurTier provides") &&
                mainCode.contains("discardAllSharedBlurLayers()"),
        )
    }

    @Test
    fun `vibraDamageBoundary uses lightweight graphicsLayer without redundant DamageNodeHolder`() {
        val sharedBlurFile = File(vibraUiDir(), "components/VibraSharedBlur.kt")
        val sharedBlurCode = stripComments(sharedBlurFile.readText())
        assertTrue(
            "vibraDamageBoundary must isolate invalidations directly via graphicsLayer without a redundant DamageNodeHolder.",
            sharedBlurCode.contains("fun Modifier.vibraDamageBoundary(): Modifier = this.graphicsLayer") &&
                !sharedBlurCode.contains("DamageNodeHolder"),
        )
    }
}
