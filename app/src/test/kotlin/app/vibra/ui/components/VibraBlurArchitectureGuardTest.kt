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
                "profile/VibraStatsScreen.kt",
                "detail/VibraMediaDetailScaffold.kt",
                "detail/VibraArtistDetail.kt",
                "detail/VibraArtistSubScreenScaffold.kt",
                "mood/VibraMoodScreen.kt",
                "settings/VibraSettingsComponents.kt",
                "browse/VibraBrowseScaffold.kt",
                "browse/VibraYouTubeBrowseScreen.kt",
                "history/VibraHistoryScreen.kt",
                "local/VibraLocalSongsScreen.kt",
                "downloads/VibraDownloadLibraryScreen.kt",
                "recognition/VibraMusicRecognitionDetailsScreen.kt",
                "news/VibraNewsScreen.kt",
                "news/VibraViewNewsScreen.kt",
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
                "components/VibraDialogComponents.kt",
                "components/VibraModalHost.kt",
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
                "profile/VibraProfileScreen.kt",
                "profile/VibraStatsScreen.kt",
                "detail/VibraArtistDetail.kt",
                "detail/VibraArtistSubScreenScaffold.kt",
                "detail/VibraMediaDetailScaffold.kt",
                "mood/VibraMoodScreen.kt",
                "player/VibraPlayer.kt",
                "player/VibraQueue.kt",
                "browse/VibraBrowseScaffold.kt",
                "browse/VibraYouTubeBrowseScreen.kt",
                "history/VibraHistoryScreen.kt",
                "local/VibraLocalSongsScreen.kt",
                "downloads/VibraDownloadLibraryScreen.kt",
                "news/VibraNewsScreen.kt",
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
                "components/StatsAmbientGlow.kt",
                "mood/MoodHeroAtmosphere.kt",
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
    fun `navigation transitions never run live blur or RenderEffect in PageMotion`() {
        val pageMotionFile = File(vibraUiDir(), "shell/PageMotion.kt")
        val pageMotionCode = stripComments(pageMotionFile.readText())
        assertTrue(
            "PageMotion must keep navigation transitions blur-free (zero live .blur(), RenderEffect, or depth blur overlays) for stable 120 Hz frame pacing.",
            !pageMotionCode.contains("vibraDepthBlurOverlay(") &&
                !Regex("""\.blur\s*\(""").containsMatchIn(pageMotionCode) &&
                !pageMotionCode.contains("RenderEffect.createBlurEffect("),
        )
    }

    @Test
    fun `screens wire single-pass VibraSharedBlurLayer instead of per-card Haze blur`() {
        val requiredSharedBlurHosts =
            setOf(
                "home/VibraHomeScreen.kt",
                "profile/VibraProfileScreen.kt",
                "profile/VibraStatsScreen.kt",
                "detail/VibraArtistDetail.kt",
                "detail/VibraArtistSubScreenScaffold.kt",
                "detail/VibraMediaDetailScaffold.kt",
                "mood/VibraMoodScreen.kt",
                "shell/VibraAppShell.kt",
                "search/VibraSearchLayer.kt",
                "player/VibraPlayer.kt",
                "player/VibraQueue.kt",
                "settings/VibraSettingsComponents.kt",
                "browse/VibraBrowseScaffold.kt",
                "browse/VibraYouTubeBrowseScreen.kt",
                "history/VibraHistoryScreen.kt",
                "local/VibraLocalSongsScreen.kt",
                "downloads/VibraDownloadLibraryScreen.kt",
                "recognition/VibraMusicRecognitionDetailsScreen.kt",
                "news/VibraNewsScreen.kt",
                "news/VibraViewNewsScreen.kt",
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
    fun `hybrid 1B shape system keeps all scrolling cards and backdrops native and fixed hero surfaces on cached SmoothCornerShape`() {
        val roundingFile = File(vibraUiDir(), "theme/VibraRounding.kt")
        assertTrue("Expected file missing: theme/VibraRounding.kt", roundingFile.isFile)
        val roundingCode = stripComments(roundingFile.readText())
        assertTrue(
            "All scrolling card, row, tile, and thumbnail tokens in VibraRounding.kt must use native hardware RoundedCornerShape (Outline.Rounded -> GPU CircularRRectOp).",
            roundingCode.contains("val glassCardShape: CornerBasedShape = RoundedCornerShape(") &&
                roundingCode.contains("val glassRowShape: CornerBasedShape = RoundedCornerShape(") &&
                roundingCode.contains("val glassTileShape: CornerBasedShape = RoundedCornerShape(") &&
                roundingCode.contains("val glassThumbShape: CornerBasedShape = RoundedCornerShape(") &&
                roundingCode.contains("val homeSmallCardShape: CornerBasedShape = RoundedCornerShape(") &&
                roundingCode.contains("internal val cardShape: CornerBasedShape = RoundedCornerShape(") &&
                roundingCode.contains("internal val innerArtworkShape: CornerBasedShape = RoundedCornerShape("),
        )
        assertTrue(
            "Fixed/hero surfaces (albumCoverShape, sheetShape, menuShape, dialogShape) must stay on cached SmoothCornerShape.",
            roundingCode.contains("internal val albumCoverShape: CornerBasedShape = SmoothCornerShape(") &&
                roundingCode.contains("internal val sheetShape: CornerBasedShape = SmoothCornerShape(") &&
                roundingCode.contains("internal val menuShape: CornerBasedShape = SmoothCornerShape(") &&
                roundingCode.contains("internal val dialogShape: CornerBasedShape = SmoothCornerShape("),
        )

        val glassFile = File(vibraUiDir(), "components/VibraGlass.kt")
        assertTrue("Expected file missing: components/VibraGlass.kt", glassFile.isFile)
        val glassCode = stripComments(glassFile.readText())
        val backdropStart = glassCode.indexOf("fun VibraVirtualizedGlassGroupBackdrop(")
        val policyStart = glassCode.indexOf("object VibraBlurPolicy")
        assertTrue("Expected VibraVirtualizedGlassGroupBackdrop in VibraGlass.kt", backdropStart >= 0 && policyStart > backdropStart)
        val backdropBody = glassCode.substring(backdropStart, policyStart)
        assertTrue(
            "VibraVirtualizedGlassGroupBackdrop must use hardware RoundedCornerShape (never SmoothCornerShape in scrolling LazyColumn).",
            backdropBody.contains("RoundedCornerShape(") && !backdropBody.contains("SmoothCornerShape("),
        )

        val itemShapeStart = glassCode.indexOf("fun vibraGroupedItemShape(")
        val groupedStart = glassCode.indexOf("fun Modifier.vibraGroupedGlassItem(")
        assertTrue("Expected vibraGroupedItemShape in VibraGlass.kt", itemShapeStart >= 0 && groupedStart > itemShapeStart)
        val itemShapeBody = glassCode.substring(itemShapeStart, groupedStart)
        assertTrue(
            "vibraGroupedItemShape must use hardware RoundedCornerShape (never SmoothCornerShape in scrolling LazyColumn).",
            itemShapeBody.contains("RoundedCornerShape(") && !itemShapeBody.contains("SmoothCornerShape("),
        )

        val smoothFile = File(vibraUiDir(), "theme/SmoothCornerShape.kt")
        assertTrue("Expected file missing: theme/SmoothCornerShape.kt", smoothFile.isFile)
        val smoothCode = stripComments(smoothFile.readText())
        assertTrue(
            "SmoothCornerShape must be @Immutable, cache outlines via SmoothCornerOutlineCache, and fast-path Outline.Rounded & Outline.Rectangle.",
            smoothCode.contains("@Immutable") &&
                smoothCode.contains("SmoothCornerOutlineCache.getOrPut") &&
                smoothCode.contains("Outline.Rounded(") &&
                smoothCode.contains("Outline.Rectangle("),
        )

        val sharedBlurFile = File(vibraUiDir(), "components/VibraSharedBlur.kt")
        val sharedBlurCode = stripComments(sharedBlurFile.readText())
        assertTrue(
            "trimSharedBlurCaches() must clear SmoothCornerOutlineCache on memory trim.",
            sharedBlurCode.contains("SmoothCornerOutlineCache.clear()"),
        )
    }

    @Test
    fun `VibraShapes and LocalVibraShapes are wired into theme and centralized scrolling components use semantic tokens`() {
        val shapesFile = File(vibraUiDir(), "theme/VibraShapes.kt")
        assertTrue("Expected file missing: theme/VibraShapes.kt", shapesFile.isFile)
        val shapesCode = stripComments(shapesFile.readText())
        assertTrue(
            "VibraShapes.kt must define @Immutable VibraShapeScheme, LocalVibraShapes, and semantic tokens ExtraLarge/SheetTop/Large/Medium/Small/ExtraSmall/Pill.",
            shapesCode.contains("val LocalVibraShapes =") &&
                shapesCode.contains("val ExtraLarge:") &&
                shapesCode.contains("val SheetTop:") &&
                shapesCode.contains("val Large:") &&
                shapesCode.contains("val Medium:") &&
                shapesCode.contains("val Small:") &&
                shapesCode.contains("val ExtraSmall:") &&
                shapesCode.contains("val Pill:"),
        )

        val themeCandidates =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/ui/theme/Theme.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/ui/theme/Theme.kt"),
            )
        val themeFile = themeCandidates.firstOrNull { it.isFile } ?: error("Could not locate Theme.kt")
        val themeCode = stripComments(themeFile.readText())
        assertTrue(
            "ArchiveTuneTheme must provide LocalVibraShapes so all screens read unified semantic shapes.",
            themeCode.contains("LocalVibraShapes provides"),
        )

        val centralizedFiles =
            listOf(
                "components/VibraAlbumCover.kt",
                "settings/VibraSettingsComponents.kt",
                "home/HomeWideCards.kt",
                "home/HomeQuickAccessRow.kt",
                "home/HomeTracklistCard.kt",
                "home/HomeGridBlocks.kt",
            )
        val violations = mutableListOf<String>()
        for (rel in centralizedFiles) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            if (code.contains("RoundedCornerShape(") || code.contains("SmoothCornerShape(")) {
                violations += rel
            }
        }
        assertTrue(
            "Raw hardcoded RoundedCornerShape(...) or SmoothCornerShape(...) found in centralized scrolling Vibra components $violations. Use VibraShapes / LocalVibraRadii semantic tokens instead.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `LocalVibraBlurStack uses dynamic compositionLocalOf and LocalChromeBlurEnabled is decoupled from rememberVibraRenderMode`() {
        val glassFile = File(vibraUiDir(), "components/VibraGlass.kt")
        val glassCode = stripComments(glassFile.readText())
        assertTrue(
            "LocalVibraBlurStack must use compositionLocalOf (not staticCompositionLocalOf) so dynamic edge-blur updates only recompose readers.",
            glassCode.contains("val LocalVibraBlurStack = compositionLocalOf"),
        )

        val renderModeStart = glassCode.indexOf("fun rememberVibraRenderMode():")
        val blurTierStart = glassCode.indexOf("fun rememberVibraBlurTier():")
        assertTrue("Expected rememberVibraRenderMode in VibraGlass.kt", renderModeStart >= 0 && blurTierStart > renderModeStart)
        val renderModeBody = glassCode.substring(renderModeStart, blurTierStart)
        assertTrue(
            "rememberVibraRenderMode() must reflect device capability / power-save / reducedMotion only and never read LocalChromeBlurEnabled.",
            !renderModeBody.contains("LocalChromeBlurEnabled"),
        )

        val glassSurfaceStart = glassCode.indexOf("fun Modifier.vibraGlassSurface(")
        val glassCardStart = glassCode.indexOf("fun Modifier.vibraGlassCard(")
        assertTrue("Expected vibraGlassSurface in VibraGlass.kt", glassSurfaceStart >= 0 && glassCardStart > glassSurfaceStart)
        assertTrue(
            "vibraGlassSurface must explicitly gate live chrome blur on LocalChromeBlurEnabled.current.",
            glassCode.substring(glassSurfaceStart, glassCardStart).contains("LocalChromeBlurEnabled.current"),
        )

        val edgeFadeStart = glassCode.indexOf("fun VibraEdgeFade(")
        val edgePosStart = glassCode.indexOf("enum class EdgePosition")
        assertTrue("Expected VibraEdgeFade in VibraGlass.kt", edgeFadeStart >= 0 && edgePosStart > edgeFadeStart)
        assertTrue(
            "VibraEdgeFade must explicitly gate live chrome blur on LocalChromeBlurEnabled.current.",
            glassCode.substring(edgeFadeStart, edgePosStart).contains("LocalChromeBlurEnabled.current"),
        )

        val modalHostCode = stripComments(File(vibraUiDir(), "components/VibraModalHost.kt").readText())
        assertTrue(
            "VibraModalHost must explicitly gate live overlay scrim blur on LocalChromeBlurEnabled.current.",
            modalHostCode.contains("LocalChromeBlurEnabled.current"),
        )

        val searchLayerCode = stripComments(File(vibraUiDir(), "search/VibraSearchLayer.kt").readText())
        assertTrue(
            "SearchTopEdgeBlur in VibraSearchLayer must explicitly gate live edge blur on LocalChromeBlurEnabled.current.",
            searchLayerCode.contains("LocalChromeBlurEnabled.current"),
        )
    }

    @Test
    fun `scrolling chrome VibraSharedBlurLayer hosts throttle captures to 32ms`() {
        val requiredThrottledUiLayers =
            listOf(
                "detail/VibraArtistDetail.kt" to "ArtistChrome",
                "detail/VibraArtistSubScreenScaffold.kt" to "ArtistSubChrome",
                "detail/VibraArtistSubScreenScaffold.kt" to "ArtistGridChrome",
                "detail/VibraMediaDetailScaffold.kt" to "MediaDetailChrome",
                "profile/VibraProfileScreen.kt" to "ProfileChrome",
                "profile/VibraStatsScreen.kt" to "StatsChrome",
                "mood/VibraMoodScreen.kt" to "MoodChrome",
                "settings/VibraSettingsComponents.kt" to "SettingsTop",
                "settings/VibraSettingsComponents.kt" to "SettingsScrollTop",
                "home/VibraHomeTabletLegacy.kt" to "HomeChrome",
                "search/VibraSearchLayer.kt" to "SearchFeed",
                "browse/VibraBrowseScaffold.kt" to "BrowseListChrome",
                "browse/VibraBrowseScaffold.kt" to "BrowseGridChrome",
                "browse/VibraYouTubeBrowseScreen.kt" to "YouTubeBrowseChrome",
                "history/VibraHistoryScreen.kt" to "HistoryTop",
                "local/VibraLocalSongsScreen.kt" to "LocalSongsTop",
                "downloads/VibraDownloadLibraryScreen.kt" to "DownloadsTop",
                "recognition/VibraMusicRecognitionDetailsScreen.kt" to "RecognitionDetailsTop",
                "news/VibraNewsScreen.kt" to "NewsTop",
                "news/VibraViewNewsScreen.kt" to "ViewNewsTop",
            )
        val missing = mutableListOf<String>()
        for ((rel, label) in requiredThrottledUiLayers) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            val regex =
                Regex(
                    """rememberVibraSharedBlurLayer\((?:[^()]|\([^()]*\))*"$label"(?:[^()]|\([^()]*\))*minCaptureIntervalMs\s*=\s*32L""",
                )
            if (!regex.containsMatchIn(code)) {
                missing += "$rel ($label)"
            }
        }
        val lyricsCandidates =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/ui/component/LyricsEnhanced.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/ui/component/LyricsEnhanced.kt"),
            )
        val lyricsFile = lyricsCandidates.firstOrNull { it.isFile } ?: error("Could not locate LyricsEnhanced.kt")
        val lyricsCode = stripComments(lyricsFile.readText())
        val lyricsRegex =
            Regex(
                """rememberVibraSharedBlurLayer\((?:[^()]|\([^()]*\))*"PlayerLyrics"(?:[^()]|\([^()]*\))*minCaptureIntervalMs\s*=\s*32L""",
            )
        if (!lyricsRegex.containsMatchIn(lyricsCode)) {
            missing += "LyricsEnhanced.kt (PlayerLyrics)"
        }
        assertTrue(
            "Scrolling shared blur layers missing minCaptureIntervalMs = 32L throttle: $missing.",
            missing.isEmpty(),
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
            "VibraMarquee must animate in the draw phase via clipToBounds + saveLayer (no graphicsLayer/RenderNode) with static placement + clearAndSetSemantics to avoid stale hardware clip bounds, Lookahead placement crashes, and 120 FPS layout/semantics bound diffs.",
            marqueeCode.contains("translate(left = dx)") &&
                marqueeCode.contains(".clipToBounds()") &&
                marqueeCode.contains("canvas.saveLayer(") &&
                !marqueeCode.contains(".graphicsLayer") &&
                marqueeCode.contains("first.place(0, 0)") &&
                marqueeCode.contains("second.place(first.width + gapInt, 0)") &&
                !marqueeCode.contains("placeWithLayer(") &&
                marqueeCode.contains("clearAndSetSemantics"),
        )
        assertTrue(
            "VibraMarquee must measure both text copies unconditionally: measuring the second copy only on overflow crashes inside the Dock's LookaheadScope (lookahead/approach passes disagree while the width animates).",
            marqueeCode.contains("val second = measurables[1].measure(free)") &&
                !marqueeCode.contains("if (isOverflowing) measurables[1]") &&
                marqueeCode.contains("if (!isLookingAhead)"),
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

    @Test
    fun `Mobile Homepage enforces flat LazyColumn blocks, zero AGSL on Wide Card B, and zero MoreVert or live blur`() {
        val modelFiles = listOf("home/HomeFeedModels.kt", "home/HomeLayoutComposer.kt")
        for (rel in modelFiles) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            assertTrue(
                "Forbidden CoupledSection composite item found in $rel. Emit flat LazyColumn blocks with explicit spacingAfter.",
                !code.contains("CoupledSection"),
            )
        }

        val wideCardsFile = File(vibraUiDir(), "home/HomeWideCards.kt")
        assertTrue("Expected file missing: home/HomeWideCards.kt", wideCardsFile.isFile)
        val wideCardsCode = stripComments(wideCardsFile.readText())
        assertTrue(
            "Wide Card Tipo B in HomeWideCards.kt must use off-thread pre-baked StackBlur LRU (never RuntimeShader/AGSL).",
            !wideCardsCode.contains("RuntimeShader"),
        )

        val mobileHomeComponents =
            listOf(
                "home/HomeCardPrimitives.kt",
                "home/HomeQuickAccessRow.kt",
                "home/HomeWideCards.kt",
                "home/HomeTracklistCard.kt",
                "home/HomeGridBlocks.kt",
                "home/HomeCanvasAtmosphere.kt",
            )
        val violations = mutableListOf<String>()
        for (rel in mobileHomeComponents) {
            val file = File(vibraUiDir(), rel)
            assertTrue("Expected file missing: $rel", file.isFile)
            val code = stripComments(file.readText())
            if (code.contains("MoreVert") ||
                Regex("""\.blur\s*\(""").containsMatchIn(code) ||
                code.contains("CompositingStrategy.Offscreen") ||
                code.contains("vibraGlassSurface(")
            ) {
                violations += rel
            }
        }
        assertTrue(
            "Forbidden MoreVert / live .blur() / Offscreen / per-card vibraGlassSurface found in $violations.",
            violations.isEmpty(),
        )
    }

    @Test
    fun `Home refresh never blurs or dims the feed and pull-to-refresh is exclusive to Home`() {
        for (homeRel in listOf("home/VibraHomeScreen.kt", "home/VibraHomeTabletLegacy.kt")) {
            val file = File(vibraUiDir(), homeRel)
            val code = stripComments(file.readText())
            assertTrue(
                "$homeRel must never apply blocking cachedDetailBlurEffect or reloadReveal dim on the Home LazyColumn during refresh.",
                !code.contains("cachedDetailBlurEffect(") && !code.contains("holdFeedDuringReload"),
            )
        }

        val nonHomeScreens =
            listOf(
                "detail/VibraArtistDetail.kt",
                "detail/VibraMediaDetailScaffold.kt",
                "mood/VibraMoodScreen.kt",
                "profile/VibraProfileScreen.kt",
                "profile/VibraStatsScreen.kt",
                "browse/VibraBrowseScaffold.kt",
                "browse/VibraYouTubeBrowseScreen.kt",
                "history/VibraHistoryScreen.kt",
                "local/VibraLocalSongsScreen.kt",
                "downloads/VibraDownloadLibraryScreen.kt",
                "news/VibraNewsScreen.kt",
                "news/VibraViewNewsScreen.kt",
            )
        val ptrViolations = mutableListOf<String>()
        for (rel in nonHomeScreens) {
            val file = File(vibraUiDir(), rel)
            val code = stripComments(file.readText())
            if (code.contains("VibraPullToRefresh(") || code.contains("PullToRefreshBox(")) {
                ptrViolations += rel
            }
        }
        assertTrue(
            "Pull-to-refresh must be mounted exclusively in Home; found forbidden usage in $ptrViolations.",
            ptrViolations.isEmpty(),
        )
    }

    @Test
    fun `Passata 2 Compose runtime guards protect ReducedMotion, PlayButton endpoints, and Flight bounds`() {
        val motionCode = stripComments(File(vibraUiDir(), "motion/VibraMotion.kt").readText())
        assertTrue(
            "rememberReducedMotion() must read hoisted LocalReducedMotion instead of collecting PowerSave per item.",
            motionCode.contains("LocalReducedMotion.current") && !motionCode.contains("collectAsStateWithLifecycle"),
        )

        val buttonsCode = stripComments(File(vibraUiDir(), "components/VibraButtons.kt").readText())
        assertTrue(
            "VibraPlayButton must cache static LiquidMorphShape endpoints (startShape/endShape) instead of allocating on every 120 Hz spin frame.",
            buttonsCode.contains("startShape") && buttonsCode.contains("endShape"),
        )

        val avatarFlightCode = stripComments(File(vibraUiDir(), "shell/AvatarFlight.kt").readText())
        assertTrue(
            "AvatarFlight.rest must be a plain field (not mutableStateOf) so Profile scroll causes 0 overlay recompositions.",
            !avatarFlightCode.contains("var rest by mutableStateOf"),
        )

        val statsFlightCode = stripComments(File(vibraUiDir(), "shell/StatsFlight.kt").readText())
        assertTrue(
            "StatsFlightController bounds must be plain fields (not mutableStateOf) so Profile/Stats scroll causes 0 overlay recompositions.",
            !statsFlightCode.contains("var profileBounds by mutableStateOf") &&
                !statsFlightCode.contains("var statsBounds by mutableStateOf"),
        )
    }

    @Test
    fun `rememberExpansionSource persists id with rememberSaveable without UUID randomUUID`() {
        val code = stripComments(File(vibraUiDir(), "motion/ExpansionMotion.kt").readText())
        val start = code.indexOf("internal fun rememberExpansionSource()")
        val end = code.indexOf("internal fun Modifier.expansionSource(")
        assertTrue("Expected rememberExpansionSource bounds in ExpansionMotion.kt", start >= 0 && end > start)
        val body = code.substring(start, end)
        assertTrue(
            "rememberExpansionSource() must persist its id with rememberSaveable so returning pages " +
                "resolve their original ExpansionSource after NavHost back-stack leave/re-enter instead of " +
                "glitching to DepthZoom mid-close.",
            body.contains("rememberSaveable"),
        )
        assertTrue(
            "rememberExpansionSource() must avoid UUID.randomUUID() (SecureRandom overhead during scroll).",
            !body.contains("UUID.randomUUID"),
        )
    }

    @Test
    fun `opening animation is unified on VibraBrandLoader without legacy liquid splash`() {
        val mainSrcDir =
            listOf(File("src/main"), File("app/src/main")).firstOrNull { it.isDirectory }
                ?: error("Could not locate app/src/main from workingDir=${File(".").absolutePath}")
        val resDir = File(mainSrcDir, "res")
        assertTrue("Expected res dir at ${resDir.path}", resDir.isDirectory)
        assertTrue(
            "Outdated drawable/splash_liquid.xml must stay removed so launch plays only the unified Noir opening animation.",
            !File(resDir, "drawable/splash_liquid.xml").exists(),
        )
        assertTrue(
            "Static Noir splash mark drawable/splash_vibra_mark.xml must exist.",
            File(resDir, "drawable/splash_vibra_mark.xml").isFile,
        )

        val v31Styles = File(resDir, "values-v31/styles.xml").readText()
        assertTrue(
            "values-v31/styles.xml must use @drawable/splash_vibra_mark and never reference splash_liquid or a 1000ms splash duration.",
            v31Styles.contains("@drawable/splash_vibra_mark") &&
                !v31Styles.contains("splash_liquid") &&
                !v31Styles.contains("windowSplashScreenAnimationDuration"),
        )

        val splashExitFile = File(mainSrcDir, "kotlin/app/vibra/startup/SplashExit.kt")
        assertTrue("Expected SplashExit.kt", splashExitFile.isFile)
        val splashExitCode = stripComments(splashExitFile.readText())
        assertTrue(
            "SplashExit must hold PreDraw with a bounded deadline and cross-dissolve without scaling iconView.",
            splashExitCode.contains("OnPreDrawListener") &&
                !splashExitCode.contains("scaleX") &&
                !splashExitCode.contains("scaleY"),
        )

        val splashMarkXml = File(resDir, "drawable/splash_vibra_mark.xml").readText()
        assertTrue(
            "splash_vibra_mark.xml must use clean 60-70% translucent white (#A6FFFFFF) without outdated gradients or strokes.",
            splashMarkXml.contains("#A6FFFFFF") &&
                !splashMarkXml.contains("<gradient") &&
                !splashMarkXml.contains("strokeWidth"),
        )

        val brandLoaderFile = File(vibraUiDir(), "components/VibraBrandLoader.kt")
        assertTrue("Expected components/VibraBrandLoader.kt", brandLoaderFile.isFile)
        val brandLoaderCode = stripComments(brandLoaderFile.readText())
        val markStart = brandLoaderCode.indexOf("internal fun VibraGlassLogoMark(")
        assertTrue("Expected VibraGlassLogoMark in VibraBrandLoader.kt", markStart >= 0)
        val markBody = brandLoaderCode.substring(markStart)
        assertTrue(
            "VibraGlassLogoMark must render clean 60-70% white + clipped vibraSharedBlurSample without legacy bevel gradients or strokes.",
            markBody.contains("clip(VibraLogoWaveShape)") &&
                markBody.contains("vibraSharedBlurSample(") &&
                !markBody.contains("Brush.linearGradient") &&
                !markBody.contains("Brush.verticalGradient") &&
                !markBody.contains("Stroke("),
        )
        assertTrue(
            "VibraBrandLoaderOverlay must feed a 32ms-throttled, exit-frozen VibraSharedBlurLayer into the central logo.",
            brandLoaderCode.contains("minCaptureIntervalMs = 32L") &&
                brandLoaderCode.contains("vibraSharedBlurSource(") &&
                brandLoaderCode.contains("frozen = { controller.isFlyingOut }"),
        )
    }
}
